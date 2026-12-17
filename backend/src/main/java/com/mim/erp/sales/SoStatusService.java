package com.mim.erp.sales;

import com.mim.erp.accounting.BillService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;

/**
 * Delivery / payment progress of sales orders (view {@code so_progress}, V80). The delivery is the invoice,
 * so an order is CLOSED once everything is delivered and every invoice on it is settled; it goes back to
 * DELIVERED (order first) or INVOICED (challans first, day-end invoice) when a receipt match is undone.
 * Orders still being delivered, drafts and cancelled orders are left alone.
 */
@Service
@Order(210)   // after BillService has built the bill-wise items
public class SoStatusService implements BillService.PartyListener, ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SoStatusService.class);
    private final JdbcTemplate jdbc;

    public SoStatusService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    private static final String TARGET = """
        case when v.delivery_status = 'DONE' and v.remaining <= 0 then 'CLOSED'
             when v.workflow = 'DC_FIRST' then 'INVOICED' else 'DELIVERED' end
    """;

    /** Recompute the stored status of one order, one customer's orders, or (both null) every order. */
    public int refresh(UUID soId, UUID customerId) {
        return jdbc.update("""
            update sales_order s set status = %s, updated_at = now()
            from so_progress v
            where v.so_id = s.id and s.status in ('DELIVERED', 'INVOICED', 'CLOSED') and v.delivery_status = 'DONE'
              and (?::uuid is null or s.id = ?::uuid) and (?::uuid is null or s.customer_id = ?::uuid)
              and s.status <> %s
        """.formatted(TARGET, TARGET), soId, soId, customerId, customerId);
    }

    public String status(UUID soId) {
        return jdbc.queryForObject("select status from sales_order where id = ?", String.class, soId);
    }

    @Override
    public void partyChanged(String partyType, UUID partyId) {
        if (partyType == null || "CUSTOMER".equals(partyType)) refresh(null, partyId);
    }

    @Override
    public void run(ApplicationArguments args) {
        int n = refresh(null, null);
        if (n > 0) log.info("Sales order status brought in line with deliveries and receipts: {}", n);
    }

    /** Progress of orders (all when ids is null) keyed by order id. */
    public Map<UUID, Map<String, Object>> progress(Collection<UUID> ids) {
        List<Map<String, Object>> rows = ids == null
            ? jdbc.queryForList("select * from so_progress")
            : ids.isEmpty() ? List.of()
            : jdbc.queryForList("select * from so_progress where so_id in (" + String.join(",", Collections.nCopies(ids.size(), "?")) + ")",
                ids.toArray());
        Map<UUID, Map<String, Object>> out = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            BigDecimal invoiced = bd(r.get("invoiced")), remaining = bd(r.get("remaining"));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("soId", r.get("so_id"));
            m.put("status", r.get("status"));
            m.put("deliveryStatus", r.get("delivery_status"));
            // nothing on account: a cash sale (paid at the counter) or a free delivery is settled
            boolean settledOutright = invoiced.signum() == 0
                && (!"CREDIT".equals(r.get("payment_mode")) || "DONE".equals(r.get("delivery_status")));
            m.put("payStatus", settledOutright ? "PAID" : invoiced.signum() == 0 ? "UNPAID" : remaining.signum() <= 0 ? "PAID"
                : remaining.compareTo(invoiced) < 0 ? "PARTIAL" : "UNPAID");
            m.put("invoiced", invoiced);
            m.put("paid", invoiced.subtract(remaining.max(BigDecimal.ZERO)));
            m.put("remaining", remaining);
            out.put((UUID) r.get("so_id"), m);
        }
        return out;
    }

    /** Customer invoices (one per delivery / day-end invoice, plus openings), newest first. */
    public List<Map<String, Object>> invoices(UUID customerId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            select ci.*, c.code as customer_code, c.name as customer_name, c.name_bn as customer_name_bn,
                   c.mobile as customer_mobile,
                   -- the bill the customer holds is the sales invoice; a day-end challan has none until it is consolidated
                   case when ci.source_type = 'SALES_DELIVERY' then ci.so_no else ci.doc_no end as bill_no,
                   -- the challan(s) this amount was delivered on: named by the delivery's entry, or sent with the sale itself
                   coalesce(ci.dc_no, substring(je.narration from '^Delivery (\\S+) against '),
                       (select string_agg(d.dc_no, ', ' order by d.token_no) from delivery_challan d
                        where d.so_id = ci.so_id and d.created_at = je.created_at)) as challan_no
            from customer_invoice ci join customer c on c.id = ci.customer_id
            join party_item i on i.id = ci.item_id left join journal_entry je on je.id = i.journal_id
            where (?::uuid is null or ci.customer_id = ?::uuid)
            order by ci.doc_date desc, (select so.created_at from sales_order so where so.id = ci.so_id) desc nulls last, ci.doc_no desc
        """, customerId, customerId);
        Map<UUID, List<Map<String, Object>>> paidBy = new HashMap<>();   // what settled each bill: receipts, the cash sale itself, returns
        for (Map<String, Object> p : jdbc.queryForList("""
                select x.bill_id, c.source_type, c.doc_no, so.payment_mode, sum(x.amount) as amount
                from bill_allocation x join party_item c on c.id = x.credit_id
                left join sales_order so on c.source_type in ('SALES_DELIVERY', 'SALES_INVOICE') and so.id = c.source_id
                where c.party_type = 'CUSTOMER' and (?::uuid is null or c.party_id = ?::uuid)
                group by x.bill_id, c.source_type, c.doc_no, so.payment_mode, c.doc_date
                order by c.doc_date, c.doc_no
            """, customerId, customerId)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("kind", p.get("payment_mode") != null ? p.get("payment_mode") : p.get("source_type"));
            m.put("no", com.mim.erp.common.PdfKit.docNo((String) p.get("doc_no")));
            m.put("amount", p.get("amount"));
            paidBy.computeIfAbsent((UUID) p.get("bill_id"), k -> new ArrayList<>()).add(m);
        }
        for (Map<String, Object> r : rows) {
            r.put("paid_by", paidBy.getOrDefault((UUID) r.get("item_id"), List.of()));
            BigDecimal amount = bd(r.get("amount")), open = bd(r.get("open_amount"));
            r.put("paid", amount.subtract(open.max(BigDecimal.ZERO)));
            r.put("pay_status", open.signum() <= 0 ? "PAID" : open.compareTo(amount) < 0 ? "PARTIAL" : "UNPAID");
        }
        return rows;
    }

    private static BigDecimal bd(Object o) {
        return o == null ? BigDecimal.ZERO : o instanceof BigDecimal b ? b : new BigDecimal(o.toString());
    }

    /** One customer in the Group/Sister Concern/Site tree: its own figures, plus the combined
     *  figures for it and everything nested under it (subtreeDue/subtreeQtyPending). */
    public record GroupNode(UUID id, String code, String name, String nameBn, UUID parentId, String type,
        UUID salespersonId, String salespersonName, String salespersonNameBn,
        BigDecimal ownSales, BigDecimal ownPaid, BigDecimal ownDue, BigDecimal ownQtyPending,
        BigDecimal subtreeDue, BigDecimal subtreeQtyPending) {}

    /** Due/paid (from customer_invoice) and open order quantity (from so_line), per customer, rolled
     *  up through the Group/Sister Concern/Site parent chain so a Group's row shows its whole
     *  combined outstanding and a Site's row shows just its own. */
    /** Customers with at least one cash or bank sale (cancelled orders left out). */
    public List<UUID> cashCustomerIds() {
        return jdbc.queryForList("""
            select distinct customer_id from sales_order
            where payment_mode in ('CASH', 'BANK') and status <> 'CANCELLED'
            """, UUID.class);
    }

    public List<GroupNode> groupOutstanding() {
        Map<UUID, BigDecimal[]> invoiceTotals = new HashMap<>(); // id -> [sales, due]
        for (Map<String, Object> r : jdbc.queryForList("""
                select customer_id, sum(amount) as sales, sum(greatest(open_amount, 0)) as due
                from customer_invoice group by customer_id
            """)) {
            invoiceTotals.put((UUID) r.get("customer_id"), new BigDecimal[]{bd(r.get("sales")), bd(r.get("due"))});
        }
        Map<UUID, BigDecimal> qtyPending = new HashMap<>();
        for (Map<String, Object> r : jdbc.queryForList("""
                select so.customer_id, sum(sl.qty_pending) as qty
                from so_line sl join sales_order so on so.id = sl.so_id
                where so.status in ('PENDING', 'PARTIALLY_DELIVERED')
                group by so.customer_id
            """)) {
            qtyPending.put((UUID) r.get("customer_id"), bd(r.get("qty")));
        }

        List<Map<String, Object>> customerRows = jdbc.queryForList(
            """
            select c.id, c.code, c.name, c.name_bn, c.parent_id, c.type,
                   c.salesperson_id, e.name as sp_name, e.name_bn as sp_name_bn
            from customer c left join employee e on e.id = c.salesperson_id
            """);
        Map<UUID, Map<String, Object>> byId = new LinkedHashMap<>();
        Map<UUID, List<UUID>> children = new HashMap<>();
        for (Map<String, Object> r : customerRows) {
            UUID id = (UUID) r.get("id");
            byId.put(id, r);
            children.computeIfAbsent((UUID) r.get("parent_id"), k -> new ArrayList<>()).add(id);
        }

        Map<UUID, BigDecimal> subtreeDue = new HashMap<>();
        Map<UUID, BigDecimal> subtreeQty = new HashMap<>();
        for (UUID id : byId.keySet()) computeSubtree(id, children, invoiceTotals, qtyPending, subtreeDue, subtreeQty);

        List<GroupNode> out = new ArrayList<>();
        for (Map.Entry<UUID, Map<String, Object>> e : byId.entrySet()) {
            UUID id = e.getKey();
            Map<String, Object> r = e.getValue();
            BigDecimal[] own = invoiceTotals.getOrDefault(id, new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
            BigDecimal ownSales = own[0], ownDue = own[1], ownPaid = ownSales.subtract(ownDue);
            out.add(new GroupNode(id, (String) r.get("code"), (String) r.get("name"), (String) r.get("name_bn"),
                (UUID) r.get("parent_id"), (String) r.get("type"),
                (UUID) r.get("salesperson_id"), (String) r.get("sp_name"), (String) r.get("sp_name_bn"), ownSales, ownPaid, ownDue, qtyPending.getOrDefault(id, BigDecimal.ZERO),
                subtreeDue.getOrDefault(id, BigDecimal.ZERO), subtreeQty.getOrDefault(id, BigDecimal.ZERO)));
        }
        return out;
    }

    /** Post-order walk, memoised: a node's subtree total = its own + every child's subtree total. */
    private BigDecimal[] computeSubtree(UUID id, Map<UUID, List<UUID>> children,
            Map<UUID, BigDecimal[]> invoiceTotals, Map<UUID, BigDecimal> qtyPending,
            Map<UUID, BigDecimal> subtreeDue, Map<UUID, BigDecimal> subtreeQty) {
        if (subtreeDue.containsKey(id)) return new BigDecimal[]{subtreeDue.get(id), subtreeQty.get(id)};
        BigDecimal due = invoiceTotals.getOrDefault(id, new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO})[1];
        BigDecimal qty = qtyPending.getOrDefault(id, BigDecimal.ZERO);
        for (UUID child : children.getOrDefault(id, List.of())) {
            BigDecimal[] sub = computeSubtree(child, children, invoiceTotals, qtyPending, subtreeDue, subtreeQty);
            due = due.add(sub[0]);
            qty = qty.add(sub[1]);
        }
        subtreeDue.put(id, due);
        subtreeQty.put(id, qty);
        return new BigDecimal[]{due, qty};
    }
}
