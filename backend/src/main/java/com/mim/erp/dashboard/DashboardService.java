package com.mim.erp.dashboard;

import com.mim.erp.auth.AppUser;
import com.mim.erp.auth.CurrentUserService;
import com.mim.erp.common.PdfKit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

/**
 * The home screen's number boxes, by role: warehouse staff see their warehouse's loading work, a salesperson
 * their own sales and customers, the accountant bills and money, a manager their shop, an admin everything.
 * Each box carries a few rows behind it (the list opens on click) and a link to the full page.
 * Labels are keys; the screen words them in English or Bangla.
 */
@Service
public class DashboardService {

    private static final int ROWS = 8;
    private static final UUID NONE = new UUID(0, 0);   // keeps an empty IN (...) list valid

    private final NamedParameterJdbcTemplate db;
    private final JdbcTemplate jdbc;
    private final CurrentUserService currentUser;

    public DashboardService(JdbcTemplate jdbc, CurrentUserService currentUser) {
        this.jdbc = jdbc;
        this.db = new NamedParameterJdbcTemplate(jdbc);
        this.currentUser = currentUser;
    }

    // ------------------------------------------------------------------ shared SQL pieces
    /** Value of sales order s: lines after discount, plus transport and lifting. */
    private static final String ORDER_VALUE = "(coalesce(s.transport_and_lifting, 0) + coalesce((select sum(round(l.qty * l.unit_price, 2)"
        + " - coalesce(l.discount_amt, 0)) from so_line l where l.so_id = s.id), 0))";
    /** Value of challan d's lines after discount. */
    private static final String DC_VALUE = "coalesce((select sum(round(l.qty * l.unit_price, 2) - coalesce(l.discount_amt, 0))"
        + " from dc_line l where l.dc_id = d.id), 0)";
    /** Cash and bank ledgers: the groups that hold Cash (1000) and Bank (1010). */
    private static final String CASH_BANK = "(select a.id from account a where a.group_id in (select group_id from account where code in ('1000', '1010')))";
    /** Entries that move money in or out (not a transfer between our own cash and bank ledgers, not a reversal pair). */
    private static final String MONEY_ENTRY = "je.reversed_by is null and je.reversal_of is null and exists (select 1 from journal_line x"
        + " where x.journal_id = je.id and x.account_id not in " + CASH_BANK + ")";
    private static final String CUSTOMER_NAME = "coalesce(c.name, '-')";

    private record Scope(AppUser user, List<UUID> shops, List<UUID> warehouses, UUID employeeId) {
        boolean allWarehouses() { return warehouses.isEmpty(); }
    }

    private Scope scope() {
        AppUser u = currentUser.me();
        List<UUID> wh = jdbc.queryForList("select warehouse_id from user_warehouse where user_id = ?", UUID.class, u.getId());
        return new Scope(u, new ArrayList<>(u.getShopIds()), wh, u.getEmployeeId());
    }

    private MapSqlParameterSource params(Scope s) {
        LocalDate today = LocalDate.now();
        return new MapSqlParameterSource()
            .addValue("today", today).addValue("yesterday", today.minusDays(1))
            .addValue("monthStart", today.withDayOfMonth(1)).addValue("week", today.plusDays(7))
            .addValue("me", s.user().getId()).addValue("emp", s.employeeId() == null ? NONE : s.employeeId())
            .addValue("shops", s.shops().isEmpty() ? List.of(NONE) : s.shops()).addValue("allShops", s.shops().isEmpty())
            .addValue("wh", s.warehouses().isEmpty() ? List.of(NONE) : s.warehouses()).addValue("allWh", s.allWarehouses());
    }

    // ------------------------------------------------------------------ card building
    /** One box: its number, tone (red / amber / green / blue), link, extra figures for its hint, and the rows behind it. */
    private static Map<String, Object> card(String key, Object value, boolean money, String tone, String href,
                                            Map<String, Object> sub, List<String> cols, List<List<Object>> rows) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key); m.put("value", value); m.put("money", money); m.put("tone", tone); m.put("href", href);
        m.put("sub", sub == null ? Map.of() : sub); m.put("cols", cols); m.put("rows", rows);
        return m;
    }

    private static Map<String, Object> sub(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private List<List<Object>> rows(String sql, MapSqlParameterSource p) {
        List<List<Object>> out = new ArrayList<>();
        db.query(sql, p, rs -> {
            int n = rs.getMetaData().getColumnCount();
            List<Object> r = new ArrayList<>();
            for (int i = 1; i <= n; i++) {
                Object v = rs.getObject(i);
                if (v instanceof String str && str.matches("^(SO|DC|PO|DP|RV|PV|TOKEN)-\\d{4}-\\d+$")) v = PdfKit.docNo(str);
                r.add(v instanceof java.sql.Date d ? d.toLocalDate().toString() : v);
            }
            out.add(r);
        });
        return out;
    }

    /**
     * The lists behind a box's rows: the query's first column names the row it belongs to (same text as that
     * row's first cell), the rest are the list's columns. Clicking the row on the home screen shows its list.
     */
    private Map<String, Object> drill(String sql, MapSqlParameterSource p, List<String> cols, String href) {
        Map<String, List<List<Object>>> by = new LinkedHashMap<>();
        for (List<Object> r : rows(sql, p)) {
            List<List<Object>> l = by.computeIfAbsent(String.valueOf(r.get(0)), k -> new ArrayList<>());
            if (l.size() < DRILL_ROWS) l.add(new ArrayList<>(r.subList(1, r.size())));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        by.forEach((k, l) -> out.put(k, card(k, l.size(), false, "blue", href, null, cols, l)));
        return out;
    }

    private static final int DRILL_ROWS = 30;

    /** The products on each token (challan) matching a filter on challan d. */
    private Map<String, Object> tokenProducts(MapSqlParameterSource p, String filter) {
        return drill("""
            select coalesce(d.token_no, d.dc_no), coalesce(pr.full_name, pr.name), l.qty
            from dc_line l join delivery_challan d on d.id = l.dc_id join product pr on pr.id = l.product_id
            where d.status <> 'CANCELLED' and %s order by d.created_at, pr.name
        """.formatted(filter), p, List.of("Product", "#Qty"), "/gate");
    }

    /** Names in a box's first column, for a drill query's IN list. */
    private static List<String> firstCol(Map<String, Object> card) {
        @SuppressWarnings("unchecked") List<List<Object>> r = (List<List<Object>>) card.get("rows");
        List<String> l = r.stream().map(x -> String.valueOf(x.get(0))).toList();
        return l.isEmpty() ? List.of("") : l;
    }

    private BigDecimal num(String sql, MapSqlParameterSource p) {
        BigDecimal v = db.queryForObject(sql, p, BigDecimal.class);
        return v == null ? BigDecimal.ZERO : v;
    }

    private static String tone(BigDecimal v, String whenAny) { return v.signum() > 0 ? whenAny : "green"; }

    // ------------------------------------------------------------------ entry point
    @Transactional(readOnly = true)
    public Map<String, Object> dashboard() {
        Scope s = scope();
        MapSqlParameterSource p = params(s);
        String role = s.user().getRole();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("role", role);
        List<Map<String, Object>> cards = switch (role) {
            case "INVENTORY" -> warehouse(p);
            case "SALESPERSON" -> salesperson(p);
            case "ACCOUNTANT" -> accountant(p);
            case "MANAGER" -> manager(p);
            case "ADMIN" -> admin(p);
            case "ACCOUNTS_OFFICER" -> officer(p);
            default -> List.of();
        };
        out.put("cards", cards);
        if ("INVENTORY".equals(role)) {
            out.put("warehouses", jdbc.queryForList("select id, name from warehouse order by name"));
            out.put("warehouseId", s.warehouses().isEmpty() ? null : s.warehouses().get(0));
        }
        if ("ADMIN".equals(role)) {
            out.put("chart", rows("""
                select g.dd::date, coalesce((select sum(%s) from sales_order s where s.status <> 'CANCELLED' and s.order_date = g.dd::date), 0)
                     + coalesce((select sum(%s) from delivery_challan d where d.so_id is null and d.status <> 'CANCELLED' and d.challan_date = g.dd::date), 0)
                from generate_series(:today::date - 6, :today::date, interval '1 day') g(dd) order by 1
            """.formatted(ORDER_VALUE, DC_VALUE), p));
            out.put("top", rows("""
                select coalesce(pr.full_name, pr.name), sum(round(l.qty * l.unit_price, 2) - coalesce(l.discount_amt, 0)) v
                from dc_line l join delivery_challan d on d.id = l.dc_id join product pr on pr.id = l.product_id
                where d.status <> 'CANCELLED' and d.challan_date >= :monthStart
                group by 1 order by v desc limit 5
            """, p));
        }
        return out;
    }

    /** The warehouse whose work a user's dashboard counts (null = every warehouse). */
    @Transactional
    public void setMyWarehouse(UUID warehouseId) {
        UUID me = currentUser.me().getId();
        jdbc.update("delete from user_warehouse where user_id = ?", me);
        if (warehouseId != null) jdbc.update("insert into user_warehouse (user_id, warehouse_id) values (?, ?)", me, warehouseId);
    }

    // ------------------------------------------------------------------ warehouse staff
    private List<Map<String, Object>> warehouse(MapSqlParameterSource p) {
        String inWh = "(:allWh or d.warehouse_id in (:wh))";
        List<Map<String, Object>> cards = new ArrayList<>();

        List<List<Object>> toLoad = rows("""
            select coalesce(d.token_no, d.dc_no), coalesce(so.so_no, d.dc_no), %s,
                   (select sum(l.qty) from dc_line l where l.dc_id = d.id), floor(extract(epoch from now() - d.created_at) / 60)::int
            from delivery_challan d left join sales_order so on so.id = d.so_id left join customer c on c.id = d.customer_id
            where d.status <> 'CANCELLED' and d.collected_at is null and d.challan_date >= :today::date - 30 and %s
            order by d.created_at
        """.formatted(CUSTOMER_NAME, inWh), p);
        Map<String, Object> loadCard = card("toLoad", toLoad.size(), false, toLoad.isEmpty() ? "green" : "red", "/gate", null,
            List.of("Token", "Sales invoice", "Customer", "#Items", "~Waiting"), toLoad.stream().limit(ROWS).toList());
        loadCard.put("drill", tokenProducts(p, "d.collected_at is null and d.challan_date >= :today::date - 30 and " + inWh));
        cards.add(loadCard);

        List<List<Object>> loaded = rows("""
            select coalesce(d.token_no, d.dc_no), %s, to_char(d.collected_at at time zone 'Asia/Dhaka', 'HH24:MI'), coalesce(u.full_name, u.username, '-')
            from delivery_challan d left join customer c on c.id = d.customer_id left join app_user u on u.id = d.collected_by
            where d.status <> 'CANCELLED' and (d.collected_at at time zone 'Asia/Dhaka')::date = :today and %s
            order by d.collected_at desc
        """.formatted(CUSTOMER_NAME, inWh), p);
        Map<String, Object> loadedCard = card("loadedToday", loaded.size(), false, "green", "/sales/challans", null,
            List.of("Token", "Customer", "Loaded at", "By"), loaded.stream().limit(ROWS).toList());
        loadedCard.put("drill", tokenProducts(p, "(d.collected_at at time zone 'Asia/Dhaka')::date = :today and " + inWh));
        cards.add(loadedCard);

        cards.add(waitingForStock(p));
        cards.add(goodsComingIn(p));
        cards.add(runningLow(p, true));
        return cards;
    }

    private Map<String, Object> waitingForStock(MapSqlParameterSource p) {
        return waitingForStock(p, "true");
    }

    /** Sold but not yet delivered (backorders), optionally only some orders. */
    private Map<String, Object> waitingForStock(MapSqlParameterSource p, String filter) {
        String pending = "l.qty_pending > 0 and s.status not in ('CANCELLED', 'DRAFT')"
            + " and not exists (select 1 from product sp where sp.id = l.product_id and sp.is_service) and " + filter;
        List<List<Object>> r = rows("""
            select s.so_no, %s, s.order_date, count(*), sum(l.qty_pending)
            from so_line l join sales_order s on s.id = l.so_id left join customer c on c.id = s.customer_id
            where %s group by s.id, s.so_no, c.name, s.order_date order by s.order_date, s.so_no
        """.formatted(CUSTOMER_NAME, pending), p);
        long lines = r.stream().mapToLong(x -> ((Number) x.get(3)).longValue()).sum();
        Map<String, Object> c = card("waitingStock", r.size(), false, r.isEmpty() ? "green" : "amber", "/sales/orders", sub("lines", lines),
            List.of("Sales invoice", "Customer", "Ordered on", "#Products", "#Still to deliver"), r.stream().limit(ROWS).toList());
        c.put("drill", drill("""
            select s.so_no, coalesce(pr.full_name, pr.name), l.qty, l.qty - l.qty_pending, l.qty_pending,
                   coalesce((select sum(sl.qty_remaining) from stock_layer sl where sl.product_id = l.product_id), 0)
            from so_line l join sales_order s on s.id = l.so_id join product pr on pr.id = l.product_id
            where s.id in (select s.id from so_line l join sales_order s on s.id = l.so_id where %s)
            order by s.so_no, l.line_no
        """.formatted(pending), p, List.of("Product", "#Ordered", "#Delivered", "#Still to deliver", "#In stock"), "/sales/orders"));
        return c;
    }

    private Map<String, Object> goodsComingIn(MapSqlParameterSource p) {
        List<List<Object>> r = rows("""
            select po.po_no, coalesce(sp.name, '-'), sum(l.qty_balance), po.order_date
            from purchase_order po join po_line l on l.po_id = po.id left join supplier sp on sp.id = po.supplier_id
            where po.status = 'OPEN' and l.qty_balance > 0
            group by po.id, po.po_no, sp.name, po.order_date order by po.order_date
        """, p);
        Map<String, Object> c = card("comingIn", r.size(), false, "blue", "/purchase/receive", null,
            List.of("Purchase Invoice", "Supplier", "#Still to receive", "Ordered on"), r.stream().limit(ROWS).toList());
        c.put("drill", drill("""
            select po.po_no, coalesce(pr.full_name, pr.name), l.qty_ordered, l.qty_ordered - l.qty_balance - coalesce(l.qty_closed, 0), l.qty_balance
            from po_line l join purchase_order po on po.id = l.po_id join product pr on pr.id = l.product_id
            where po.status = 'OPEN' and l.qty_balance > 0 order by po.po_no, l.line_no
        """, p, List.of("Product", "#Ordered", "#Received", "#Still to receive"), "/purchase/receive"));
        return c;
    }

    /** Products sold in the last 30 days with less than about a week's sales left in stock. */
    /**
     * Products we have stocked before and now have none of, in any warehouse. Products never bought are
     * left out (most of the catalogue), so the list is the ones that ran out. Newest sellers first.
     */
    private Map<String, Object> outOfStock(MapSqlParameterSource p) {
        List<List<Object>> r = rows("""
            with st as (select product_id, sum(qty_remaining) q, max(received_date) last_in from stock_layer group by 1),
                 sold as (select l.product_id, max(d.challan_date) last_out,
                                 coalesce(sum(l.qty) filter (where d.challan_date >= :today::date - 30), 0) q30
                          from dc_line l join delivery_challan d on d.id = l.dc_id where d.status <> 'CANCELLED' group by 1)
            select coalesce(pr.full_name, pr.name), s.q30, s.last_out, st.last_in
            from st join product pr on pr.id = st.product_id left join sold s on s.product_id = st.product_id
            where st.q <= 0 and pr.active and not pr.is_service
            order by s.q30 desc nulls last, s.last_out desc nulls last, pr.name
        """, p);
        return card("outOfStock", r.size(), false, r.isEmpty() ? "green" : "red", "/inventory/stock", null,
            List.of("Product", "#Sold in 30 days", "Last sold", "Last received"), r.stream().limit(200).toList());
    }

    private Map<String, Object> runningLow(MapSqlParameterSource p, boolean ownWarehouse) { return runningLow(p, ownWarehouse, ROWS); }

    private Map<String, Object> runningLow(MapSqlParameterSource p, boolean ownWarehouse, int limit) {
        String wd = ownWarehouse ? "(:allWh or d.warehouse_id in (:wh))" : "true";
        String ws = ownWarehouse ? "(:allWh or sl.warehouse_id in (:wh))" : "true";
        List<List<Object>> r = rows("""
            with sold as (select l.product_id, sum(l.qty) q from dc_line l join delivery_challan d on d.id = l.dc_id
                          where d.status <> 'CANCELLED' and d.challan_date >= :today::date - 30 and %s group by 1),
                 stock as (select sl.product_id, sum(sl.qty_remaining) q from stock_layer sl where %s group by 1)
            select coalesce(pr.full_name, pr.name), coalesce(st.q, 0), s.q
            from sold s join product pr on pr.id = s.product_id left join stock st on st.product_id = s.product_id
            where not pr.is_service and coalesce(st.q, 0) < s.q / 4
            order by coalesce(st.q, 0) / nullif(s.q, 0), s.q desc
        """.formatted(wd, ws), p);
        Map<String, Object> c = card("runningLow", r.size(), false, r.isEmpty() ? "green" : "red", "/inventory/stock", null,
            List.of("Product", "#In stock", "#Sold in 30 days"), r.stream().limit(limit).toList());
        c.put("drill", drill("""
            select * from (
              select coalesce(pr.full_name, pr.name) product, w.name wh,
                     coalesce((select sum(sl.qty_remaining) from stock_layer sl where sl.product_id = pr.id and sl.warehouse_id = w.id), 0) st,
                     coalesce((select sum(l.qty) from dc_line l join delivery_challan d on d.id = l.dc_id where l.product_id = pr.id
                               and d.warehouse_id = w.id and d.status <> 'CANCELLED' and d.challan_date >= :today::date - 30), 0) sold
              from product pr cross join warehouse w where coalesce(pr.full_name, pr.name) in (:names)) x
            where st <> 0 or sold <> 0 order by product, st desc, wh
        """, new MapSqlParameterSource(p.getValues()).addValue("names", firstCol(c)),
            List.of("Warehouse", "#In stock", "#Sold in 30 days"), "/inventory/stock"));
        return c;
    }

    // ------------------------------------------------------------------ salesperson
    private List<Map<String, Object>> salesperson(MapSqlParameterSource p) {
        List<Map<String, Object>> cards = new ArrayList<>();
        String mine = "s.status <> 'CANCELLED' and s.salesperson_id = :me";
        List<List<Object>> today = rows("""
            select s.so_no, %s, %s, s.payment_mode from sales_order s left join customer c on c.id = s.customer_id
            where %s and s.order_date = :today order by s.created_at desc
        """.formatted(CUSTOMER_NAME, ORDER_VALUE, mine), p);
        BigDecimal todayTotal = today.stream().map(r -> (BigDecimal) r.get(2)).reduce(BigDecimal.ZERO, BigDecimal::add);
        cards.add(card("mySalesToday", todayTotal, true, "green", "/sales/orders", sub("count", today.size()),
            List.of("Sales invoice", "Customer", "$Amount", "Payment"), today.stream().limit(ROWS).toList()));

        List<List<Object>> month = rows("""
            select %s, sum(%s) v, count(*) from sales_order s left join customer c on c.id = s.customer_id
            where %s and s.order_date >= :monthStart group by 1 order by v desc
        """.formatted(CUSTOMER_NAME, ORDER_VALUE, mine), p);
        BigDecimal monthTotal = month.stream().map(r -> (BigDecimal) r.get(1)).reduce(BigDecimal.ZERO, BigDecimal::add);
        long monthCount = month.stream().mapToLong(r -> ((Number) r.get(2)).longValue()).sum();
        cards.add(card("mySalesMonth", monthTotal, true, "blue", "/sales/orders", sub("count", monthCount),
            List.of("Customer", "$Amount", "#Sales"), month.stream().limit(ROWS).toList()));

        String myCustomers = "c.salesperson_id = :emp";
        cards.add(customerDues(p, myCustomers, "myDues"));

        cards.add(waitingForStock(p, "s.salesperson_id = :me"));

        List<List<Object>> near = rows("""
            select c.name, c.credit_limit, round(100 * b.bal / c.credit_limit)
            from customer c join (select i.party_id, sum(case when i.kind = 'BILL' then i.amount else -i.amount end) bal
                                  from party_item i where i.party_type = 'CUSTOMER' group by 1) b on b.party_id = c.id
            where %s and c.credit_limit > 0 and b.bal >= 0.9 * c.credit_limit order by b.bal / c.credit_limit desc
        """.formatted(myCustomers), p);
        cards.add(card("nearLimit", near.size(), false, near.isEmpty() ? "green" : "red", "/sales/customer-report", null,
            List.of("Customer", "$Credit limit", "#Used %"), near.stream().limit(ROWS).toList()));

        List<List<Object>> quotes = rows("""
            select d.code, coalesce(d.customer_name, '-'), d.total, d.demo_date from demo_invoice d
            where d.so_id is null and d.demo_date >= :today::date - 30 and d.created_by = :me order by d.demo_date desc
        """, p);
        cards.add(card("openQuotes", quotes.size(), false, "blue", "/sales/demo-invoice", null,
            List.of("Slip", "Customer", "$Amount", "Made on"), quotes.stream().limit(ROWS).toList()));
        return cards;
    }

    /** What customers owe (bills less money and credit notes not yet matched), with the overdue part. */
    private Map<String, Object> customerDues(MapSqlParameterSource p, String customerFilter, String key) {
        List<List<Object>> r = rows("""
            select c.name, sum(ci.open_amount) v, sum(ci.open_amount) filter (where ci.due_date < :today), min(ci.due_date) filter (where ci.due_date < :today)
            from customer_invoice ci join customer c on c.id = ci.customer_id
            where ci.open_amount > 0 and %s group by c.name order by 3 desc nulls last, 2 desc
        """.formatted(customerFilter), p);
        BigDecimal due = r.stream().map(x -> (BigDecimal) x.get(1)).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal overdue = r.stream().map(x -> x.get(2) == null ? BigDecimal.ZERO : (BigDecimal) x.get(2)).reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<String, Object> c = card(key, due, true, tone(overdue, "red"), "/accounting/customer-invoices", sub("overdue", overdue, "customers", r.size()),
            List.of("Customer", "$Due", "$Overdue", "Overdue since"), r.stream().limit(ROWS).toList());
        c.put("drill", drill("""
            select c.name, coalesce(ci.so_no, ci.doc_no), ci.doc_date, ci.due_date, ci.open_amount
            from customer_invoice ci join customer c on c.id = ci.customer_id
            where ci.open_amount > 0 and c.name in (:names) order by c.name, ci.due_date, ci.doc_date
        """, new MapSqlParameterSource(p.getValues()).addValue("names", firstCol(c)),
            List.of("Bill no.", "Bill date", "Due date", "$Due"), "/accounting/customer-invoices"));
        return c;
    }

    // ------------------------------------------------------------------ accountant
    private List<Map<String, Object>> accountant(MapSqlParameterSource p) {
        List<Map<String, Object>> cards = new ArrayList<>();
        List<List<Object>> bills = rows("""
            select * from (
              select coalesce(ci.so_no, ci.doc_no) no, 'Sales' kind, c.name, sum(ci.amount) amt
              from customer_invoice ci join customer c on c.id = ci.customer_id
              where ci.source_type <> 'OPENING' and ci.doc_date = :today group by 1, 3
              union all
              select coalesce(b.supplier_invoice_no, b.bill_no), 'Supplier', sp.name, b.total
              from supplier_bill b join supplier sp on sp.id = b.supplier_id where b.status = 'POSTED' and b.bill_date = :today) x
            order by 2, 1
        """, p);
        long sales = bills.stream().filter(r -> "Sales".equals(r.get(1))).count();
        cards.add(card("billsToday", bills.size(), false, "blue", "/accounting/customer-invoices",
            sub("sales", sales, "supplier", bills.size() - sales), List.of("Bill no.", "Type", "Party", "$Amount"), bills.stream().limit(ROWS).toList()));

        cards.add(money(p, "in", "receivedToday", ":today", "green"));
        cards.add(money(p, "out", "paidToday", ":today", "amber"));

        List<List<Object>> balances = rows("""
            select a.name, coalesce((select sum(o.debit - o.credit) from opening_balance o join financial_year f on f.id = o.financial_year_id and f.is_current
                                     where o.account_id = a.id), 0)
                 + coalesce((select sum(jl.debit - jl.credit) from journal_line jl where jl.account_id = a.id), 0) bal,
                   a.code = '1000' or exists (select 1 from account_group g where g.id = a.group_id and g.code = 'A-CH') as cash
            from account a where a.id in %s and a.active order by a.code
        """.formatted(CASH_BANK), p);
        BigDecimal cash = balances.stream().filter(r -> Boolean.TRUE.equals(r.get(2))).map(r -> (BigDecimal) r.get(1)).reduce(BigDecimal.ZERO, BigDecimal::add);   // main cash and the shops' cash
        BigDecimal bank = balances.stream().filter(r -> !Boolean.TRUE.equals(r.get(2))).map(r -> (BigDecimal) r.get(1)).reduce(BigDecimal.ZERO, BigDecimal::add);
        cards.add(card("cashInHand", cash, true, cash.signum() < 0 ? "red" : "blue", "/accounting/trial-balance", sub("bank", bank),
            List.of("Ledger", "$Balance"), balances.stream().map(r -> List.of(r.get(0), r.get(1))).filter(r -> ((BigDecimal) r.get(1)).signum() != 0).limit(ROWS).toList()));

        cards.add(customerDues(p, "true", "customerDues"));
        cards.add(supplierDue(p));
        cards.add(notBilled(p));
        return cards;
    }

    /** Money in (debits to cash / bank) or out (credits) on a day, entry by entry. */
    private Map<String, Object> money(MapSqlParameterSource p, String dir, String key, String from, String tone) {
        String side = "in".equals(dir) ? "jl.debit" : "jl.credit";
        List<List<Object>> r = rows("""
            select je.entry_no, left(je.narration, 60), sum(%s) v from journal_line jl join journal_entry je on je.id = jl.journal_id
            where jl.account_id in %s and je.entry_date between %s and :today and %s
            group by je.id, je.entry_no, je.narration having sum(%s) > 0 order by je.created_at desc
        """.formatted(side, CASH_BANK, from, MONEY_ENTRY, side), p);
        BigDecimal total = r.stream().map(x -> (BigDecimal) x.get(2)).reduce(BigDecimal.ZERO, BigDecimal::add);
        return card(key, total, true, tone, "in".equals(dir) ? "/accounting/receipts" : "/accounting/payments", sub("count", r.size()),
            List.of("Entry", "Details", "$Amount"), r.stream().limit(ROWS).toList());
    }

    private Map<String, Object> supplierDue(MapSqlParameterSource p) {
        List<List<Object>> r = rows("""
            with due as (
              select i.party_id, min(i.due_date) first_due, sum(i.amount - coalesce((select sum(x.amount) from bill_allocation x where x.bill_id = i.id), 0)) amt
              from party_item i where i.party_type = 'SUPPLIER' and i.kind = 'BILL' and i.due_date <= :week
                and i.amount > coalesce((select sum(x.amount) from bill_allocation x where x.bill_id = i.id), 0)
              group by 1),
            bal as (
              select i.party_id, sum(case when i.kind = 'BILL' then i.amount else -i.amount end) owed
              from party_item i where i.party_type = 'SUPPLIER' group by 1)
            -- payments not yet matched to a bill still reduce what is due: never more than the supplier's balance
            select sp.name, d.first_due, least(d.amt, b.owed) v
            from due d join bal b on b.party_id = d.party_id join supplier sp on sp.id = d.party_id
            where least(d.amt, b.owed) > 0 order by 2
        """, p);
        BigDecimal total = r.stream().map(x -> (BigDecimal) x.get(2)).reduce(BigDecimal.ZERO, BigDecimal::add);
        return card("supplierDue", total, true, tone(total, "amber"), "/accounting/payments", sub("suppliers", r.size()),
            List.of("Supplier", "Due date", "$Amount"), r.stream().limit(ROWS).toList());
    }

    private Map<String, Object> notBilled(MapSqlParameterSource p) {
        List<List<Object>> r = rows("""
            select g.grn_no, sp.name, gb.to_bill, g.receipt_date from grn_billing gb join goods_receipt g on g.id = gb.grn_id
            join purchase_order po on po.id = g.po_id join supplier sp on sp.id = po.supplier_id
            where gb.bill_id is null and gb.to_bill > 0 order by g.receipt_date
        """, p);
        return card("notBilled", r.size(), false, r.isEmpty() ? "green" : "red", "/accounting/supplier-bills/new", null,
            List.of("Goods receipt", "Supplier", "$Value", "Received"), r.stream().limit(ROWS).toList());
    }

    // ------------------------------------------------------------------ manager
    private List<Map<String, Object>> manager(MapSqlParameterSource p) {
        List<Map<String, Object>> cards = new ArrayList<>();
        cards.add(salesBySeller(p));
        cards.add(waitingForStock(p, SHOP));
        cards.add(customerDues(p, "true", "customerDues"));
        cards.add(runningLow(p, false));
        cards.add(overrides(p, SHOP));
        return cards;
    }

    /** Accounts officer keys in other people's sales: the day by salesperson, what is still to deliver, and low stock. */
    private List<Map<String, Object>> officer(MapSqlParameterSource p) {
        return List.of(salesBySeller(p), waitingForStock(p, SHOP), runningLow(p, false));
    }

    private static final String SHOP = "(:allShops or s.shop_id in (:shops))";

    /** Today's sales in the user's shops, one row per salesperson. */
    private Map<String, Object> salesBySeller(MapSqlParameterSource p) {
        String shop = SHOP;
        List<List<Object>> bySeller = rows("""
            select coalesce(u.full_name, u.username, '-'), sum(%s) filter (where s.order_date = :today) t,
                   sum(%s) filter (where s.order_date = :yesterday), count(*) filter (where s.order_date = :today)
            from sales_order s left join app_user u on u.id = s.salesperson_id
            where s.status <> 'CANCELLED' and s.order_date between :yesterday and :today and %s
            group by 1 order by 2 desc nulls last
        """.formatted(ORDER_VALUE, ORDER_VALUE, shop), p);
        BigDecimal today = bySeller.stream().map(r -> r.get(1) == null ? BigDecimal.ZERO : (BigDecimal) r.get(1)).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal yesterday = bySeller.stream().map(r -> r.get(2) == null ? BigDecimal.ZERO : (BigDecimal) r.get(2)).reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<String, Object> sellerCard = card("salesToday", today, true, "green", "/sales/orders", sub("yesterday", yesterday, "change", change(today, yesterday)),
            List.of("Salesperson", "$Today", "$Yesterday", "#Sales"), bySeller.stream().filter(r -> r.get(1) != null).limit(ROWS).toList());
        sellerCard.put("drill", drill("""
            select coalesce(u.full_name, u.username, '-'), s.so_no, %s, %s, s.payment_mode
            from sales_order s left join app_user u on u.id = s.salesperson_id left join customer c on c.id = s.customer_id
            where s.status <> 'CANCELLED' and s.order_date = :today and %s order by 1, s.so_no
        """.formatted(CUSTOMER_NAME, ORDER_VALUE, shop), p, List.of("Sales invoice", "Customer", "$Amount", "Payment"), "/sales/orders"));
        return sellerCard;
    }

    private static BigDecimal change(BigDecimal now, BigDecimal before) {
        return before.signum() == 0 ? null : now.subtract(before).multiply(BigDecimal.valueOf(100)).divide(before, 0, RoundingMode.HALF_UP);
    }

    /** Today's price and credit-limit overrides, edits and cancellations: things a manager should look at. */
    private Map<String, Object> overrides(MapSqlParameterSource p, String shop) {
        String flagged = """
              select s.so_no, 'Price outside band' what, l.price_override_by who, coalesce(pr.full_name, pr.name) why
              from so_line l join sales_order s on s.id = l.so_id join product pr on pr.id = l.product_id
              where l.price_override_by is not null and s.order_date = :today and %s
              union all
              select s.so_no, 'Credit limit passed', s.credit_override_by, null from sales_order s
              where s.credit_override_by is not null and s.order_date = :today and %s
              union all
              select s.so_no, case when s.status = 'CANCELLED' then 'Sale cancelled' else 'Sale edited' end, null, s.change_reason
              from sales_order s where s.change_reason is not null and (s.updated_at at time zone 'Asia/Dhaka')::date = :today and %s
        """.formatted(shop, shop, shop);
        List<List<Object>> r = rows("select * from (" + flagged + ") x order by 1", p);
        Map<String, Object> c = card("overrides", r.size(), false, r.isEmpty() ? "green" : "amber", "/sales/orders", null,
            List.of("Sales invoice", "What", "By", "Why"), r.stream().limit(ROWS).toList());
        c.put("drill", drill("""
            select s.so_no, coalesce(pr.full_name, pr.name), l.qty, l.unit_price,
                   case when pr.price_lower is null and pr.price_upper is null then '-'
                        else coalesce(pr.price_lower::text, '') || ' - ' || coalesce(pr.price_upper::text, '') end,
                   coalesce(l.price_override_by, '')
            from so_line l join sales_order s on s.id = l.so_id join product pr on pr.id = l.product_id
            where s.so_no in (select so_no from (%s) f) order by s.so_no, l.line_no
        """.formatted(flagged), p,
            List.of("Product", "#Qty", "$Price", "Price band", "Approved by"), "/sales/orders"));
        return c;
    }

    // ------------------------------------------------------------------ admin
    private List<Map<String, Object>> admin(MapSqlParameterSource p) {
        List<Map<String, Object>> cards = new ArrayList<>();

        List<List<Object>> byShop = rows("""
            select sh.name, sum(x.v) filter (where x.dd = :today), sum(x.v) from (
              select s.shop_id, s.order_date as dd, %s v from sales_order s where s.status <> 'CANCELLED' and s.order_date >= :monthStart
              union all
              select d.shop_id, d.challan_date, %s from delivery_challan d where d.so_id is null and d.status <> 'CANCELLED' and d.challan_date >= :monthStart
            ) x left join shop sh on sh.id = x.shop_id group by sh.name order by 3 desc
        """.formatted(ORDER_VALUE, DC_VALUE), p);
        BigDecimal today = byShop.stream().map(r -> r.get(1) == null ? BigDecimal.ZERO : (BigDecimal) r.get(1)).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal month = byShop.stream().map(r -> (BigDecimal) r.get(2)).reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<String, Object> salesCard = card("salesToday", today, true, "green", "/sales/orders", sub("month", month),
            List.of("Shop", "$Today", "$This month"), byShop.stream().limit(ROWS).toList());
        salesCard.put("drill", drill("""
            select * from (
              select sh.name shop, s.so_no no, coalesce(c.name, '-') cust, coalesce(u.full_name, u.username, '-') who, %s v, s.payment_mode pay
              from sales_order s left join shop sh on sh.id = s.shop_id left join customer c on c.id = s.customer_id
              left join app_user u on u.id = s.salesperson_id
              where s.status <> 'CANCELLED' and s.order_date = :today
              union all
              select sh.name, d.dc_no, coalesce(c.name, '-'), coalesce(u.full_name, u.username, '-'), %s, 'CREDIT'
              from delivery_challan d left join shop sh on sh.id = d.shop_id left join customer c on c.id = d.customer_id
              left join app_user u on u.id = d.salesperson_id
              where d.so_id is null and d.status <> 'CANCELLED' and d.challan_date = :today) x
            order by shop, no
        """.formatted(ORDER_VALUE, DC_VALUE), p, List.of("Sales invoice", "Customer", "Salesperson", "$Amount", "Payment"), "/sales/orders"));
        cards.add(salesCard);

        List<List<Object>> purchases = rows("""
            select sp.name, sum(g.goods_value) filter (where g.receipt_date = :today), sum(g.goods_value) v
            from goods_receipt g join purchase_order po on po.id = g.po_id join supplier sp on sp.id = po.supplier_id
            where g.receipt_date >= :monthStart group by sp.name order by 2 desc nulls last, v desc
        """, p);
        BigDecimal pToday = purchases.stream().map(r -> r.get(1) == null ? BigDecimal.ZERO : (BigDecimal) r.get(1)).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal pMonth = purchases.stream().map(r -> (BigDecimal) r.get(2)).reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<String, Object> buyCard = card("purchasesToday", pToday, true, "blue", "/purchase/orders", sub("month", pMonth),
            List.of("Supplier", "$Today", "$This month"), purchases.stream().limit(ROWS).toList());
        buyCard.put("drill", drill("""
            select sp.name, g.grn_no, g.receipt_date, po.po_no, g.goods_value
            from goods_receipt g join purchase_order po on po.id = g.po_id join supplier sp on sp.id = po.supplier_id
            where g.receipt_date >= :monthStart order by sp.name, g.receipt_date desc
        """, p, List.of("Goods receipt", "Received", "Purchase Invoice", "$Value"), "/purchase/receive"));
        cards.add(buyCard);

        Map<String, Object> in = money(p, "in", "collectedToday", ":today", "green");
        BigDecimal inMonth = num("""
            select coalesce(sum(jl.debit), 0) from journal_line jl join journal_entry je on je.id = jl.journal_id
            where jl.account_id in %s and je.entry_date between :monthStart and :today and %s
        """.formatted(CASH_BANK, MONEY_ENTRY), p);
        ((Map<String, Object>) in.get("sub")).put("month", inMonth);
        String inToday = """
            from journal_line jl join journal_entry je on je.id = jl.journal_id join account a on a.id = jl.account_id
            where jl.account_id in %s and je.entry_date = :today and jl.debit > 0 and %s
        """.formatted(CASH_BANK, MONEY_ENTRY);
        in.put("cols", List.of("Ledger", "$Amount", "#Entries"));
        in.put("rows", rows("select a.name, sum(jl.debit), count(*) " + inToday + " group by a.name order by 2 desc", p));
        in.put("drill", drill("select a.name, je.entry_no, left(je.narration, 70), jl.debit " + inToday + " order by a.name, je.created_at desc",
            p, List.of("Entry", "Details", "$Amount"), "/accounting/receipts"));
        cards.add(in);

        BigDecimal income = num("""
            select coalesce(sum(jl.credit - jl.debit), 0) from journal_line jl join journal_entry je on je.id = jl.journal_id
            join account a on a.id = jl.account_id where (a.type = 'INCOME' or a.trade_discount) and je.entry_date between :monthStart and :today
        """, p);
        BigDecimal cost = num("""
            select coalesce(sum(jl.debit - jl.credit), 0) from journal_line jl join journal_entry je on je.id = jl.journal_id
            join account a on a.id = jl.account_id where a.code in ('5000', '5050') and je.entry_date between :monthStart and :today
        """, p);
        BigDecimal gross = income.subtract(cost);
        cards.add(card("profitMonth", gross, true, gross.signum() < 0 ? "red" : "green", "/accounting/pnl",
            sub("margin", income.signum() == 0 ? null : gross.multiply(BigDecimal.valueOf(100)).divide(income, 1, RoundingMode.HALF_UP)),
            List.of("", "$Amount"), List.of(List.of("Sales", income), List.of("Cost of goods sold", cost), List.of("Gross profit", gross))));
        Map<String, Object> profitCard = cards.get(cards.size() - 1);
        Map<String, Object> pd = new LinkedHashMap<>();
        pd.putAll(drill("""
            select 'Sales', a.name, sum(jl.credit - jl.debit) from journal_line jl join journal_entry je on je.id = jl.journal_id
            join account a on a.id = jl.account_id where (a.type = 'INCOME' or a.trade_discount) and je.entry_date between :monthStart and :today
            group by a.name having sum(jl.credit - jl.debit) <> 0
            union all
            select 'Cost of goods sold', a.name, sum(jl.debit - jl.credit) from journal_line jl join journal_entry je on je.id = jl.journal_id
            join account a on a.id = jl.account_id where a.code in ('5000', '5050') and je.entry_date between :monthStart and :today
            group by a.name having sum(jl.debit - jl.credit) <> 0
        """, p, List.of("Ledger", "$Amount"), "/accounting/pnl"));
        pd.putAll(drill("""
            select 'Gross profit', coalesce(pr.full_name, pr.name), sum(round(l.qty * l.unit_price, 2) - coalesce(l.discount_amt, 0)) s,
                   sum(round(l.qty * coalesce(l.unit_cost, 0), 2)) c,
                   sum(round(l.qty * l.unit_price, 2) - coalesce(l.discount_amt, 0) - round(l.qty * coalesce(l.unit_cost, 0), 2)) g
            from dc_line l join delivery_challan d on d.id = l.dc_id join product pr on pr.id = l.product_id
            where d.status <> 'CANCELLED' and d.challan_date between :monthStart and :today
            group by 2 order by g desc
        """, p, List.of("Product", "$Sales", "$Cost", "$Profit"), "/accounting/pnl"));
        profitCard.put("drill", pd);

        Map<String, Object> dues = customerDues(p, "true", "customersOwe");
        cards.add(dues);

        // what we owe (suppliers with a bill balance) apart from advances paid (suppliers we paid ahead): never netted
        List<List<Object>> owe = rows("""
            select sp.name, sum(case when i.kind = 'BILL' then i.amount else -i.amount end) v
            from party_item i join supplier sp on sp.id = i.party_id where i.party_type = 'SUPPLIER'
            group by sp.name having sum(case when i.kind = 'BILL' then i.amount else -i.amount end) <> 0 order by v desc
        """, p);
        BigDecimal oweTotal = owe.stream().map(r -> (BigDecimal) r.get(1)).filter(v -> v.signum() > 0).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal advance = owe.stream().map(r -> (BigDecimal) r.get(1)).filter(v -> v.signum() < 0).reduce(BigDecimal.ZERO, BigDecimal::add).negate();
        Map<String, Object> due7 = supplierDue(p);
        cards.add(card("weOwe", oweTotal, true, tone((BigDecimal) due7.get("value"), "amber"), "/accounting/supplier-bills",
            sub("dueWeek", due7.get("value"), "advance", advance), List.of("Supplier", "$Amount"),
            owe.stream().filter(r -> ((BigDecimal) r.get(1)).signum() > 0).limit(ROWS).toList()));
        Map<String, Object> oweCard = cards.get(cards.size() - 1);
        oweCard.put("drill", drill("""
            select sp.name, coalesce(i.doc_no, '-'), i.doc_date, i.due_date,
                   i.amount - coalesce((select sum(x.amount) from bill_allocation x where x.bill_id = i.id), 0) open
            from party_item i join supplier sp on sp.id = i.party_id
            where i.party_type = 'SUPPLIER' and i.kind = 'BILL' and sp.name in (:names)
              and i.amount > coalesce((select sum(x.amount) from bill_allocation x where x.bill_id = i.id), 0)
            order by sp.name, i.due_date nulls last, i.doc_date
        """, new MapSqlParameterSource(p.getValues()).addValue("names", firstCol(oweCard)),
            List.of("Bill no.", "Bill date", "Due date", "$Due"), "/accounting/supplier-bills"));

        List<List<Object>> stock = rows("""
            select w.name, sum(sl.qty_remaining * sl.unit_cost) v from stock_layer sl join warehouse w on w.id = sl.warehouse_id
            where sl.qty_remaining > 0 group by w.name order by v desc
        """, p);
        BigDecimal stockValue = stock.stream().map(r -> (BigDecimal) r.get(1)).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
        Map<String, Object> low = runningLow(p, false, 200);
        cards.add(card("stockValue", stockValue, true, "blue", "/inventory/stock", sub("low", low.get("value")),
            List.of("Warehouse", "$Value"), stock.stream().limit(ROWS).toList()));
        cards.get(cards.size() - 1).put("drill", drill("""
            select w.name, coalesce(pr.full_name, pr.name), sum(sl.qty_remaining), sum(sl.qty_remaining * sl.unit_cost) v
            from stock_layer sl join warehouse w on w.id = sl.warehouse_id join product pr on pr.id = sl.product_id
            where sl.qty_remaining > 0 group by w.name, 2 order by w.name, v desc
        """, p, List.of("Product", "#In stock", "$Value"), "/inventory/stock"));

        List<List<Object>> warn = new ArrayList<>();
        BigDecimal openingDiff = num("""
            select coalesce(sum(o.debit - o.credit), 0) from opening_balance o join financial_year f on f.id = o.financial_year_id and f.is_current
        """, p);
        if (openingDiff.signum() != 0) warn.add(List.of("Opening balance difference", openingDiff.abs().toPlainString()));
        Integer failed = jdbc.queryForObject("select count(*) from audit_log where action = 'login_failed' and created_at > now() - interval '7 days'", Integer.class);
        if (failed != null && failed > 0) warn.add(List.of("Failed logins (7 days)", failed));
        Map<String, Object> unbilled = notBilled(p);
        // a warning with a list behind it: clicking its row on the home screen shows that list
        Map<String, Object> drill = new LinkedHashMap<>();
        if (((Number) unbilled.get("value")).intValue() > 0) {
            warn.add(List.of("Goods received, not billed", unbilled.get("value")));
            drill.put("Goods received, not billed", unbilled);
        }
        if (((Number) low.get("value")).intValue() > 0) {
            warn.add(List.of("Products running low", low.get("value")));
            drill.put("Products running low", low);
        }
        Map<String, Object> out = outOfStock(p);
        if (((Number) out.get("value")).intValue() > 0) {
            warn.add(List.of("Products out of stock", out.get("value")));
            drill.put("Products out of stock", out);
        }
        Map<String, Object> warnings = card("warnings", warn.size(), false, warn.isEmpty() ? "green" : "red", null, null, List.of("Warning", "Detail"), warn);
        warnings.put("drill", drill);
        cards.add(warnings);
        return cards;
    }
}
