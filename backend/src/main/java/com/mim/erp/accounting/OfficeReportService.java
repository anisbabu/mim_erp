package com.mim.erp.accounting;

import com.mim.erp.common.ApiException;
import com.mim.erp.common.PdfKit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

import static com.mim.erp.accounting.ReportService.bd;

/**
 * The two reports the office printed from its old software, read from our own books:
 * the Cash Book (Detail) and the Debtor Wise Profitability Statement.
 */
@Service
public class OfficeReportService {

    private static final BigDecimal ZERO = BigDecimal.ZERO;
    /** Ledgers that have a cash book; banks have their own bank book. */
    private static final Set<String> CASH_CODES = Set.of("1000", "1300");
    /** Money columns of the profitability statement, in print order. */
    static final List<String> COLS = List.of("opening", "qty", "bill", "adjDr", "total", "collection", "adjCr",
        "totalCollection", "returns", "cost", "profit", "closing");

    private final JdbcTemplate jdbc;

    public OfficeReportService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /**
     * Where balances start from: the last financial year begun by {@code to} that has opening balances. A period that
     * starts before it (a calendar year, say) works its opening back from there, so the closing still agrees with the ledger.
     */
    private record Base(String yearId, String start) {}

    private Base base(LocalDate from, LocalDate to) {
        if (to.isBefore(from)) throw new ApiException("'To' date is before 'From' date");
        return jdbc.query("""
            select id, start_date from financial_year f where start_date <= ?::date
              and exists (select 1 from opening_balance o where o.financial_year_id = f.id)
            order by start_date desc limit 1
        """, (rs, i) -> new Base(rs.getString(1), rs.getString(2)), to.toString())
            .stream().findFirst().orElse(new Base(null, "1900-01-01"));
    }

    /** Debit-positive balance before {@code from}, per ledger. Parameters: {@link #openingArgs}. */
    private static final String OPENING = """
        select account_id, sum(n) as n from (
            select account_id, debit - credit as n from opening_balance where financial_year_id = ?::uuid
            union all
            select jl.account_id, case when je.entry_date >= ?::date and je.entry_date < ?::date then jl.debit - jl.credit
                                       when je.entry_date >= ?::date and je.entry_date < ?::date then jl.credit - jl.debit end
            from journal_line jl join journal_entry je on je.id = jl.journal_id
            where je.entry_date >= least(?::date, ?::date) and je.entry_date < greatest(?::date, ?::date)) z
        group by account_id""";

    private static Object[] openingArgs(Base b, LocalDate from) {
        String s = b.start(), f = from.toString();
        return new Object[]{b.yearId(), s, f, f, s, s, f, s, f};
    }

    // ------------------------------------------------------------------ cash book (detail)
    /**
     * Every voucher that moved cash, with the ledgers on its other side and the running balance. A voucher with more
     * than one of them reads "As per Details" and lists each. The stock and cost side of a sale is not cash, so it is left out.
     */
    public Map<String, Object> cashBook(String code, LocalDate from, LocalDate to) {
        if (!CASH_CODES.contains(code) && !Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from shop s join account a on a.id = s.cash_account_id where a.code = ?)", Boolean.class, code)))
            throw new ApiException("The cash book is for Cash, Petty Cash or the cash of a shop");
        Base b = base(from, to);
        Map<String, Object> acct = jdbc.queryForList("select id, code, name, name_bn from account where code = ?", code)
            .stream().findFirst().orElseThrow(() -> new ApiException("Ledger not found"));
        UUID id = (UUID) acct.get("id");

        List<Object> args = new ArrayList<>(Arrays.asList(openingArgs(b, from)));   // the year id may be null
        args.add(id);
        BigDecimal opening = jdbc.queryForList("select n from (" + OPENING + ") o where account_id = ?", BigDecimal.class, args.toArray())
            .stream().findFirst().orElse(ZERO);

        Map<UUID, Map<String, Object>> byEntry = new LinkedHashMap<>();
        for (Map<String, Object> r : jdbc.queryForList("""
            select je.id, je.entry_date, je.entry_no, je.narration, je.reversal_of is not null as reversal,
                   coalesce(o.source_type, je.source_type, 'JOURNAL') as kind, m.n,
                   coalesce(o.source_id, je.source_id) as source_id,
                   coalesce(p.voucher_no, cv.voucher_no, pc.voucher_no, so.so_no, dc.dc_no, sr.return_no, je.entry_no) as voucher
            from (select jl.journal_id, sum(jl.debit - jl.credit) as n from journal_line jl join journal_entry e on e.id = jl.journal_id
                  where jl.account_id = ? and e.entry_date between ?::date and ?::date group by jl.journal_id) m
            join journal_entry je on je.id = m.journal_id
            left join journal_entry o on o.id = je.reversal_of
            left join payment p on p.id = coalesce(o.source_id, je.source_id)
            left join contra_voucher cv on cv.id = coalesce(o.source_id, je.source_id)
            left join petty_cash_voucher pc on pc.id = coalesce(o.source_id, je.source_id)
            left join sales_order so on so.id = coalesce(o.source_id, je.source_id)
            left join delivery_challan dc on dc.id = coalesce(o.source_id, je.source_id)
            left join sales_return sr on sr.id = coalesce(o.source_id, je.source_id)
            where m.n <> 0
        """, id, from.toString(), to.toString())) {
            BigDecimal n = bd(r.get("n"));
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("date", String.valueOf(r.get("entry_date"))); o.put("entryNo", r.get("entry_no"));
            o.put("kind", r.get("kind")); o.put("reversal", r.get("reversal"));
            o.put("sourceId", r.get("source_id"));
            o.put("voucher", PdfKit.docNo((String) r.get("voucher"))); o.put("narration", r.get("narration"));
            o.put("debit", n.max(ZERO)); o.put("credit", n.negate().max(ZERO));
            o.put("details", new ArrayList<Map<String, Object>>());
            byEntry.put((UUID) r.get("id"), o);
        }
        for (Map<String, Object> r : jdbc.queryForList("""
            with entry as (
                select je.id, coalesce(o.source_type, je.source_type) in ('SALES_DELIVERY','SALES_INVOICE','SALES_RETURN') as sale
                from journal_entry je left join journal_entry o on o.id = je.reversal_of
                where je.entry_date between ?::date and ?::date
                  and exists (select 1 from journal_line c where c.journal_id = je.id and c.account_id = ?)
            ), leg as (
                select e.id, e.sale and (a.code in ('4000','4010') or a.trade_discount) as goods, a.code, a.name, a.name_bn, jl.debit - jl.credit as n, jl.id as line_id
                from entry e join journal_line jl on jl.journal_id = e.id join account a on a.id = jl.account_id
                where jl.account_id <> ?
                  and not (e.sale and (a.code in ('1200','5000','5050') or a.party_type is not distinct from 'SUPPLIER'))
            )
            select id, goods, case when goods then '4000' else code end as code, min(name) as name, min(name_bn) as name_bn, sum(n) as n
            from leg group by id, goods, case when goods then '4000' else code end, case when goods then null else line_id end
            having sum(n) <> 0
            order by id, goods desc, abs(sum(n)) desc
        """, from.toString(), to.toString(), id, id)) {
            Map<String, Object> e = byEntry.get((UUID) r.get("id"));
            if (e == null) continue;
            boolean goods = Boolean.TRUE.equals(r.get("goods")), transport = "4400".equals(r.get("code"));
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("name", goods ? "Cash Sales A/c" : transport ? "Transport & Lifting" : r.get("name"));
            d.put("nameBn", goods ? "নগদ বিক্রয়" : transport ? "পরিবহন ও উঠানামা" : r.get("name_bn"));
            d.put("amount", r.get("n"));   // debit-positive
            details(e).add(d);
        }

        List<Map<String, Object>> rows = new ArrayList<>(byEntry.values());
        rows.sort(Comparator.comparing((Map<String, Object> r) -> (String) r.get("date"))
            .thenComparing(r -> rank((String) r.get("kind")))
            .thenComparing(r -> String.valueOf(r.get("voucher"))).thenComparing(r -> String.valueOf(r.get("entryNo"))));
        BigDecimal run = opening, dr = ZERO, cr = ZERO;
        for (Map<String, Object> r : rows) {
            dr = dr.add(bd(r.get("debit"))); cr = cr.add(bd(r.get("credit")));
            run = run.add(bd(r.get("debit"))).subtract(bd(r.get("credit")));
            r.put("balance", run);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("account", acct); out.put("from", from.toString()); out.put("to", to.toString());
        out.put("opening", opening); out.put("rows", rows);
        out.put("totalDebit", dr); out.put("totalCredit", cr); out.put("closing", run);
        // both sides of the account agree once the opening and the balance carried down are put in
        out.put("grandTotal", dr.add(opening.max(ZERO)).add(run.negate().max(ZERO)));
        return out;
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> details(Map<String, Object> row) { return (List<Map<String, Object>>) row.get("details"); }

    /** Order within a day, as on the office's sheet: contra, payments, receipts, sales, then the rest. */
    private static int rank(String kind) {
        return switch (kind) {
            case "CONTRA" -> 0;
            case "PAYMENT", "PETTY_CASH" -> 1;
            case "RECEIPT" -> 2;
            case "SALES_DELIVERY", "SALES_INVOICE" -> 3;
            case "SALES_RETURN" -> 4;
            default -> 5;
        };
    }

    // ------------------------------------------------------------------ debtor wise profitability
    /**
     * One line per customer: opening + bills + debit adjustments - collection - returns = closing, and
     * bills - returns - cost = profit.
     *   Bill         value billed incl. transport, after discount; cash sales too.
     *   Collection   receipts, and money taken with a sale (less money refunded on a return).
     *   Adj          discount and tax deducted on a receipt, and journals on the customer's ledger.
     *   Qty and cost goods sent out in the period less goods returned, as in the sales profit report.
     * VAT, if charged, is in the bill but is not profit. Customers with nothing to show are left out.
     * @param order "group" puts each customer group together; anything else lists customers A-Z, a heading at each change of group
     */
    public Map<String, Object> debtorProfit(LocalDate from, LocalDate to, String order) {
        Base b = base(from, to);
        String f = from.toString(), t = to.toString();
        Map<UUID, Map<String, BigDecimal>> sums = new HashMap<>();

        for (Map<String, Object> r : jdbc.queryForList("select a.party_id, sum(o.n) as n from (" + OPENING
                + ") o join account a on a.id = o.account_id where a.party_type = 'CUSTOMER' group by a.party_id", openingArgs(b, from)))
            add(sums, r, "opening", "n");

        for (Map<String, Object> r : jdbc.queryForList("""
            with entry as (   -- a reversal counts as the kind of entry it undoes
                select je.id, coalesce(o.source_type, je.source_type, 'JOURNAL') as kind, coalesce(o.source_id, je.source_id) as doc
                from journal_entry je left join journal_entry o on o.id = je.reversal_of
                where je.entry_date between ?::date and ?::date
            ), party as (
                select e.id, e.kind, a.party_id, sum(jl.debit - jl.credit) as n
                from entry e join journal_line jl on jl.journal_id = e.id
                join account a on a.id = jl.account_id and a.party_type = 'CUSTOMER'
                group by e.id, e.kind, a.party_id
            ), other as (
                select e.id, e.kind, e.doc,
                       coalesce(sum(jl.credit - jl.debit) filter (where a.code in ('4000','4010','4400','2100') or a.trade_discount), 0) as revenue,
                       coalesce(sum(jl.credit - jl.debit) filter (where a.code = '2100'), 0) as vat,
                       coalesce(sum(jl.debit - jl.credit) filter (where a.code in ('5500','1460','1470')), 0) as adj
                from entry e join journal_line jl on jl.journal_id = e.id join account a on a.id = jl.account_id
                where e.kind in ('SALES_DELIVERY','SALES_INVOICE','SALES_RETURN','RECEIPT')
                group by e.id, e.kind, e.doc
            ), moved as (
                select coalesce(p.party_id, so.customer_id, dc.customer_id, sr.customer_id) as party_id,
                       case when x.kind = 'SALES_RETURN' then 0 else x.revenue end as bill,
                       case when x.kind = 'SALES_RETURN' then -x.revenue else 0 end as returns,
                       x.vat, x.revenue - coalesce(p.n, 0) as collection, 0 as adj_dr, 0 as adj_cr
                from other x left join party p on p.id = x.id
                left join sales_order so on so.id = x.doc left join delivery_challan dc on dc.id = x.doc left join sales_return sr on sr.id = x.doc
                where x.kind <> 'RECEIPT'
                union all
                select p.party_id, 0, 0, 0, -p.n - x.adj, 0, x.adj
                from other x join party p on p.id = x.id where x.kind = 'RECEIPT'
                union all
                select p.party_id, 0, 0, 0, 0, greatest(p.n, 0), greatest(-p.n, 0)
                from party p where p.kind not in ('SALES_DELIVERY','SALES_INVOICE','SALES_RETURN','RECEIPT')
            )
            select party_id, sum(bill) as bill, sum(returns) as returns, sum(vat) as vat, sum(collection) as collection,
                   sum(adj_dr) as adj_dr, sum(adj_cr) as adj_cr
            from moved group by party_id
        """, f, t)) {
            add(sums, r, "bill", "bill"); add(sums, r, "returns", "returns"); add(sums, r, "vat", "vat");
            add(sums, r, "collection", "collection"); add(sums, r, "adjDr", "adj_dr"); add(sums, r, "adjCr", "adj_cr");
        }

        for (Map<String, Object> r : jdbc.queryForList("""
            select party_id, sum(qty) as qty, round(sum(cost), 2) as cost from (
                select coalesce(o.customer_id, d.customer_id) as party_id, l.qty, l.qty * coalesce(l.unit_cost, 0) as cost
                from dc_line l join delivery_challan d on d.id = l.dc_id left join sales_order o on o.id = d.so_id
                where d.challan_date between ?::date and ?::date and d.status <> 'CANCELLED' and (o.id is null or o.status <> 'CANCELLED')
                union all
                select r.customer_id, -l.qty, -l.qty * coalesce(l.unit_cost, 0)
                from sales_return_line l join sales_return r on r.id = l.return_id
                where r.return_date between ?::date and ?::date) x
            group by party_id
        """, f, t, f, t)) {
            add(sums, r, "qty", "qty"); add(sums, r, "cost", "cost");
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> c : jdbc.queryForList("""
            select c.id, c.code, c.name, c.name_bn, c.type = 'INDIVIDUAL' as walk_in, g.id as group_id, g.name as group_name, g.name_bn as group_name_bn
            from customer c left join customer g on g.id = c.parent_id
        """)) {
            Map<String, BigDecimal> m = sums.get((UUID) c.get("id"));
            if (m == null || m.values().stream().allMatch(v -> v.signum() == 0)) continue;
            boolean walkIn = Boolean.TRUE.equals(c.get("walk_in")), grouped = c.get("group_id") != null;
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", c.get("id")); o.put("code", c.get("code")); o.put("name", c.get("name")); o.put("nameBn", c.get("name_bn"));
            o.put("walkIn", walkIn);
            o.put("groupKey", walkIn ? "CASH" : grouped ? c.get("group_id").toString() : "NONE");
            o.put("group", walkIn ? "Cash in Hand" : grouped ? c.get("group_name") : "Sundry Debtors");
            o.put("groupBn", walkIn ? "হাতে নগদ" : grouped ? c.get("group_name_bn") : "বিবিধ দেনাদার");
            for (String k : COLS) o.put(k, m.getOrDefault(k, ZERO));
            o.put("total", bd(o.get("opening")).add(bd(o.get("bill"))).add(bd(o.get("adjDr"))));
            o.put("totalCollection", bd(o.get("collection")).add(bd(o.get("adjCr"))));
            o.put("profit", bd(o.get("bill")).subtract(bd(o.get("returns"))).subtract(m.getOrDefault("vat", ZERO)).subtract(bd(o.get("cost"))));
            o.put("closing", bd(o.get("total")).subtract(bd(o.get("totalCollection"))).subtract(bd(o.get("returns"))));
            rows.add(o);
        }
        Comparator<Map<String, Object>> byName = Comparator.comparing((Map<String, Object> r) -> String.valueOf(r.get("name")).trim().toLowerCase(Locale.ROOT))
            .thenComparing(r -> String.valueOf(r.get("code")));
        Comparator<Map<String, Object>> cashFirst = Comparator.comparing(r -> !Boolean.TRUE.equals(r.get("walkIn")));
        rows.sort("group".equalsIgnoreCase(order)
            ? cashFirst.thenComparing(r -> String.valueOf(r.get("group")).toLowerCase(Locale.ROOT)).thenComparing(r -> (String) r.get("groupKey")).thenComparing(byName)
            : cashFirst.thenComparing(byName));

        List<Map<String, Object>> groups = new ArrayList<>();
        List<Map<String, Object>> cur = null;
        String key = null;
        for (Map<String, Object> r : rows) {
            if (!r.get("groupKey").equals(key)) {
                key = (String) r.get("groupKey");
                cur = new ArrayList<>();
                Map<String, Object> g = new LinkedHashMap<>();
                g.put("name", r.get("group")); g.put("nameBn", r.get("groupBn")); g.put("rows", cur);
                groups.add(g);
            }
            cur.add(r);
        }
        for (Map<String, Object> g : groups) g.put("totals", totals(rowsOf(g)));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", f); out.put("to", t); out.put("customers", rows.size());
        out.put("groups", groups); out.put("totals", totals(rows));
        return out;
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> rowsOf(Map<String, Object> m) { return (List<Map<String, Object>>) m.get("rows"); }

    private static void add(Map<UUID, Map<String, BigDecimal>> sums, Map<String, Object> r, String key, String col) {
        sums.computeIfAbsent((UUID) r.get("party_id"), k -> new HashMap<>()).merge(key, bd(r.get(col)), BigDecimal::add);
    }

    private static Map<String, Object> totals(List<Map<String, Object>> rows) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (String k : COLS) m.put(k, rows.stream().map(r -> bd(r.get(k))).reduce(ZERO, BigDecimal::add));
        return m;
    }
}
