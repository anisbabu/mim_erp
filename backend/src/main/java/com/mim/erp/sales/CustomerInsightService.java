package com.mim.erp.sales;

import com.mim.erp.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Customer page (everything about one customer) and the customer ranking (top customers, customers going quiet).
 * Bought = sales bills (customer_invoice, opening balances left out); owes = open bills less unapplied receipts.
 */
@Service
public class CustomerInsightService {
    private final JdbcTemplate jdbc;

    public CustomerInsightService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    private static BigDecimal bd(Object o) { return o == null ? BigDecimal.ZERO : new BigDecimal(o.toString()); }

    /** Sales bills only: opening balances are old dues, not purchases. */
    private static final String SOLD = "ci.source_type <> 'OPENING'";

    public Map<String, Object> overview(UUID customerId) {
        // credit limit, credit days and salesperson live on the group at the top; a site or sister concern inherits them
        List<Map<String, Object>> cs = jdbc.queryForList("""
            with recursive up as (
              select id, parent_id, 0 as depth from customer where id = ?
              union all select p.id, p.parent_id, up.depth + 1 from customer p join up on p.id = up.parent_id where up.depth < 10),
            root as (select id from up order by depth desc limit 1)
            select c.id, c.code, c.name, c.name_bn, c.type, c.mobile, c.address, r.credit_limit, r.credit_days,
                   e.name as salesperson, e.name_bn as salesperson_bn, e.mobile as salesperson_mobile
            from customer c cross join root join customer r on r.id = root.id
            left join employee e on e.id = r.salesperson_id where c.id = ?
        """, customerId, customerId);
        if (cs.isEmpty()) throw new ApiException("Customer not found");
        Map<String, Object> out = new LinkedHashMap<>(cs.get(0));
        LocalDate today = LocalDate.now();

        // bought: this month, this year, the same part of last year
        LocalDate y0 = today.withDayOfYear(1), ly0 = y0.minusYears(1), lyNow = today.minusYears(1);
        Map<String, Object> s = jdbc.queryForMap("""
            select coalesce(sum(amount) filter (where doc_date >= date_trunc('month', current_date)), 0) as month,
                   coalesce(sum(amount) filter (where doc_date >= ?::date), 0) as year,
                   coalesce(sum(amount) filter (where doc_date between ?::date and ?::date), 0) as last_year_same,
                   coalesce(sum(amount) filter (where doc_date >= current_date - 365), 0) as last12,
                   max(doc_date) as last_bill
            from customer_invoice ci where ci.customer_id = ? and %s
        """.formatted(SOLD), y0.toString(), ly0.toString(), lyNow.toString(), customerId);
        out.put("bought", s);

        out.putAll(dues(customerId, today));

        // goods paid for or ordered, still to be taken
        out.put("waiting", jdbc.queryForList("""
            select so.id as so_id, so.so_no, so.order_date, coalesce(p.full_name, p.name) as product, l.qty, l.qty_pending
            from so_line l join sales_order so on so.id = l.so_id join product p on p.id = l.product_id
            where so.customer_id = ? and l.qty_pending > 0 and not p.is_service and so.status not in ('CANCELLED', 'CLOSED')
            order by so.order_date, so.so_no, l.line_no
        """, customerId));

        out.put("cheques", jdbc.queryForList("""
            select cheque_no, bank_name, amount, maturity_date, status from cheque
            where customer_id = ? and status in ('PENDING', 'HOLD') order by maturity_date
        """, customerId));

        // what they usually buy (last 12 months) and the last price they got
        out.put("usual", jdbc.queryForList("""
            with l as (
              select l.product_id, l.qty, l.unit_price, so.order_date, so.so_no,
                     row_number() over (partition by l.product_id order by so.order_date desc, so.created_at desc) as rn
              from so_line l join sales_order so on so.id = l.so_id
              where so.customer_id = ? and so.status <> 'CANCELLED' and so.order_date >= current_date - 365)
            select coalesce(p.full_name, p.name) as product, p.sku, sum(l.qty) as qty, count(*) as times,
                   max(l.order_date) as last_date, max(l.unit_price) filter (where l.rn = 1) as last_price
            from l join product p on p.id = l.product_id
            group by p.id, p.full_name, p.name, p.sku order by sum(l.qty) desc limit 10
        """, customerId));

        out.put("recent", jdbc.queryForList("""
            select so.id, so.so_no, so.order_date, so.status, so.payment_mode
            from sales_order so where so.customer_id = ? order by so.order_date desc, so.created_at desc limit 8
        """, customerId));
        return out;
    }

    /** Owes (open bills less unapplied receipts) and how old the open bills are, by days past their due date. */
    Map<String, Object> dues(UUID customerId, LocalDate today) {
        List<Map<String, Object>> items = jdbc.queryForList("""
            select i.kind, i.due_date,
                   i.amount - coalesce((select sum(x.amount) from bill_allocation x where x.bill_id = i.id or x.credit_id = i.id), 0) as open
            from party_item i where i.party_type = 'CUSTOMER' and i.party_id = ?
        """, customerId);
        BigDecimal[] b = {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
        BigDecimal advance = BigDecimal.ZERO;
        LocalDate oldest = null;
        for (Map<String, Object> it : items) {
            BigDecimal open = bd(it.get("open"));
            if (open.signum() <= 0) continue;
            if ("CREDIT".equals(it.get("kind"))) { advance = advance.add(open); continue; }
            LocalDate due = ((java.sql.Date) it.get("due_date")).toLocalDate();
            long late = Math.max(0, ChronoUnit.DAYS.between(due, today));
            b[late <= 30 ? 0 : late <= 60 ? 1 : late <= 90 ? 2 : 3] = b[late <= 30 ? 0 : late <= 60 ? 1 : late <= 90 ? 2 : 3].add(open);
            if (late > 0 && (oldest == null || due.isBefore(oldest))) oldest = due;
        }
        BigDecimal bills = b[0].add(b[1]).add(b[2]).add(b[3]);
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("owes", bills.subtract(advance));
        d.put("advance", advance);
        d.put("aging", Map.of("d0_30", b[0], "d31_60", b[1], "d61_90", b[2], "over90", b[3]));
        d.put("overdueSince", oldest == null ? null : oldest.toString());
        return d;
    }

    /**
     * Every customer who bought in the last 12 months, best first: tier by what they bought (top 10% Gold,
     * next 20% Silver), whether they pay well (nothing more than 60 days late), and "gone quiet" when a
     * regular buyer (3+ bills in the year) has not bought for `quietDays`.
     */
    public Map<String, Object> ranking(int quietDays) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            with s as (
              select ci.customer_id, sum(ci.amount) as bought, count(*) as bills, max(ci.doc_date) as last_bill,
                     coalesce(sum(ci.amount) filter (where ci.doc_date >= current_date - 90), 0) as last90
              from customer_invoice ci where %s and ci.doc_date >= current_date - 365 group by ci.customer_id),
            o as (
              select i.party_id as customer_id,
                     sum(case when i.kind = 'BILL' then 1 else -1 end *
                         (i.amount - coalesce((select sum(x.amount) from bill_allocation x where x.bill_id = i.id or x.credit_id = i.id), 0))) as owes,
                     coalesce(sum(i.amount - coalesce((select sum(x.amount) from bill_allocation x where x.bill_id = i.id), 0))
                       filter (where i.kind = 'BILL' and i.due_date < current_date - 60), 0) as late60
              from party_item i where i.party_type = 'CUSTOMER' group by i.party_id)
            select c.id, c.code, c.name, c.name_bn, c.mobile, coalesce(e.name, ep.name) as salesperson,
                   s.bought, s.bills, s.last_bill, s.last90, coalesce(o.owes, 0) as owes, coalesce(o.late60, 0) as late60
            from s join customer c on c.id = s.customer_id
            left join employee e on e.id = c.salesperson_id
            left join customer pc on pc.id = c.parent_id left join employee ep on ep.id = pc.salesperson_id
            left join o on o.customer_id = c.id
            order by s.bought desc
        """.formatted(SOLD));
        int n = rows.size(), gold = Math.max(1, (int) Math.ceil(n * 0.10)), silver = Math.max(gold, (int) Math.ceil(n * 0.30));
        LocalDate today = LocalDate.now();
        List<Map<String, Object>> quiet = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Map<String, Object> r = rows.get(i);
            r.put("rank", i + 1);
            r.put("tier", i < gold ? "GOLD" : i < silver ? "SILVER" : "REGULAR");
            r.put("paysWell", bd(r.get("late60")).signum() <= 0);
            long since = ChronoUnit.DAYS.between(((java.sql.Date) r.get("last_bill")).toLocalDate(), today);
            r.put("daysSince", since);
            if (((Number) r.get("bills")).intValue() >= 3 && since >= quietDays) quiet.add(r);
        }
        quiet.sort(Comparator.comparing((Map<String, Object> r) -> bd(r.get("bought"))).reversed());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("customers", rows);
        out.put("quiet", quiet);
        out.put("quietDays", quietDays);
        return out;
    }
}
