package com.mim.erp.accounting;

import com.mim.erp.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Financial statements and ledgers, scoped to a financial year.
 * Balance = opening balance of the year + posted movement in the year.
 * Normal balances: ASSET/EXPENSE are debit-positive; LIABILITY/EQUITY/INCOME are credit-positive.
 * The year-end closing entry (source YEAR_CLOSE) is left out of the P&L so a closed year still
 * shows its profit, but it is part of the trial balance and balance sheet.
 */
@Service
public class ReportService {

    private final JdbcTemplate jdbc;
    private final FinancialYearRepository years;

    public ReportService(JdbcTemplate jdbc, FinancialYearRepository years) {
        this.jdbc = jdbc; this.years = years;
    }

    /** The financial year a report covers (null id = current year; no years at all = everything). */
    public record Period(String yearId, String name, String status, LocalDate start, LocalDate end) {}

    public Period period(UUID yearId) {
        FinancialYear fy = yearId != null
            ? years.findById(yearId).orElseThrow(() -> new ApiException("Financial year not found"))
            : years.findByIsCurrentTrue().orElse(null);
        if (fy == null) return new Period(null, "All", "OPEN", LocalDate.of(1900, 1, 1), LocalDate.of(2999, 12, 31));
        return new Period(fy.getId().toString(), fy.getName(), fy.getStatus(), fy.getStartDate(), fy.getEndDate());
    }

    /** The financial year immediately before the given one, or null. */
    public UUID previousYearId(UUID yearId) {
        Period p = period(yearId);
        return years.findAll().stream()
            .filter(y -> y.getEndDate().equals(p.start().minusDays(1)))
            .map(FinancialYear::getId).findFirst().orElse(null);
    }

    static BigDecimal bd(Object o) { return o == null ? BigDecimal.ZERO : (BigDecimal) o; }

    /** Per ledger: opening (Dr, Cr) and period debit / credit for the year, with group info. */
    public List<Map<String, Object>> accountRows(Period p, boolean excludeClose, String... types) {
        String typeList = "'" + String.join("','", types) + "'";
        String skipClose = excludeClose ? " and je.source_type is distinct from 'YEAR_CLOSE' " : " ";
        return jdbc.queryForList(
            "select a.id, a.code, a.name, a.name_bn, a.type, g.code as group_code, g.name as group_name, g.name_bn as group_name_bn, "
          + "       coalesce(ob.debit,0) as opening_debit, coalesce(ob.credit,0) as opening_credit, "
          + "       coalesce(mv.debit,0) as period_debit, coalesce(mv.credit,0) as period_credit "
          + "from account a "
          + "left join account_group g on g.id = a.group_id "
          + "left join opening_balance ob on ob.account_id = a.id and ob.financial_year_id = ?::uuid "
          + "left join ( select jl.account_id, sum(jl.debit) debit, sum(jl.credit) credit "
          + "            from journal_line jl join journal_entry je on je.id = jl.journal_id "
          + "            where je.entry_date between ?::date and ?::date" + skipClose
          + "            group by jl.account_id ) mv on mv.account_id = a.id "
          + "where a.type in (" + typeList + ") order by a.code",
            p.yearId(), p.start().toString(), p.end().toString());
    }

    static BigDecimal net(Map<String, Object> r) {
        return bd(r.get("opening_debit")).subtract(bd(r.get("opening_credit")))
            .add(bd(r.get("period_debit"))).subtract(bd(r.get("period_credit")));
    }

    private static Map<String, Object> head(Period p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("yearId", p.yearId()); m.put("yearName", p.name()); m.put("yearStatus", p.status());
        m.put("from", p.start().toString()); m.put("to", p.end().toString());
        return m;
    }

    // ------------------------------------------------------------------ trial balance
    public Map<String, Object> trialBalance(UUID yearId) {
        Period p = period(yearId);
        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal od = BigDecimal.ZERO, oc = BigDecimal.ZERO, pd = BigDecimal.ZERO, pc = BigDecimal.ZERO,
                   cd = BigDecimal.ZERO, cc = BigDecimal.ZERO;
        for (Map<String, Object> r : accountRows(p, false, "ASSET", "LIABILITY", "EQUITY", "INCOME", "EXPENSE")) {
            BigDecimal n = net(r);
            Map<String, Object> o = new LinkedHashMap<>(r);
            BigDecimal closeDr = n.signum() > 0 ? n : BigDecimal.ZERO;
            BigDecimal closeCr = n.signum() < 0 ? n.negate() : BigDecimal.ZERO;
            o.put("closing_debit", closeDr); o.put("closing_credit", closeCr);
            rows.add(o);
            od = od.add(bd(r.get("opening_debit"))); oc = oc.add(bd(r.get("opening_credit")));
            pd = pd.add(bd(r.get("period_debit"))); pc = pc.add(bd(r.get("period_credit")));
            cd = cd.add(closeDr); cc = cc.add(closeCr);
        }
        Map<String, Object> out = head(p);
        out.put("rows", rows);
        out.put("openingDebit", od); out.put("openingCredit", oc);
        out.put("periodDebit", pd); out.put("periodCredit", pc);
        out.put("closingDebit", cd); out.put("closingCredit", cc);
        out.put("balanced", cd.compareTo(cc) == 0);
        return out;
    }

    // ------------------------------------------------------------------ profit & loss (simple)
    public Map<String, Object> profitAndLoss(UUID yearId) {
        Period p = period(yearId);
        List<Map<String, Object>> income = new ArrayList<>(), expense = new ArrayList<>();
        BigDecimal ti = BigDecimal.ZERO, te = BigDecimal.ZERO;
        for (Map<String, Object> r : accountRows(p, true, "INCOME", "EXPENSE")) {
            boolean inc = "INCOME".equals(r.get("type"));
            BigDecimal amt = inc ? bd(r.get("period_credit")).subtract(bd(r.get("period_debit")))
                                 : bd(r.get("period_debit")).subtract(bd(r.get("period_credit")));
            if (amt.signum() == 0) continue;
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("code", r.get("code")); o.put("name", r.get("name")); o.put("nameBn", r.get("name_bn"));
            o.put("groupCode", r.get("group_code")); o.put("groupName", r.get("group_name"));
            o.put("amount", amt);
            if (inc) { income.add(o); ti = ti.add(amt); } else { expense.add(o); te = te.add(amt); }
        }
        Map<String, Object> out = head(p);
        out.put("income", income); out.put("expense", expense);
        out.put("totalIncome", ti); out.put("totalExpense", te);
        out.put("netProfit", ti.subtract(te));
        return out;
    }

    // ------------------------------------------------------------------ balance sheet (simple)
    public Map<String, Object> balanceSheet(UUID yearId) {
        Period p = period(yearId);
        List<Map<String, Object>> assets = new ArrayList<>(), liabilities = new ArrayList<>(), equity = new ArrayList<>();
        BigDecimal ta = BigDecimal.ZERO, tl = BigDecimal.ZERO, te = BigDecimal.ZERO, plNet = BigDecimal.ZERO;
        for (Map<String, Object> r : accountRows(p, false, "ASSET", "LIABILITY", "EQUITY", "INCOME", "EXPENSE")) {
            BigDecimal n = net(r);
            String type = (String) r.get("type");
            if ("INCOME".equals(type) || "EXPENSE".equals(type)) { plNet = plNet.add(n); continue; }
            if (n.signum() == 0) continue;
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("code", r.get("code")); o.put("name", r.get("name")); o.put("nameBn", r.get("name_bn"));
            o.put("groupCode", r.get("group_code")); o.put("groupName", r.get("group_name"));
            o.put("amount", "ASSET".equals(type) ? n : n.negate());
            switch (type) {
                case "ASSET" -> { assets.add(o); ta = ta.add(n); }
                case "LIABILITY" -> { liabilities.add(o); tl = tl.add(n.negate()); }
                default -> { equity.add(o); te = te.add(n.negate()); }
            }
        }
        // profit of the year not yet closed into Retained Earnings (zero once the year is closed)
        BigDecimal profit = plNet.negate();
        BigDecimal totalEquity = te.add(profit);
        BigDecimal totalLE = tl.add(totalEquity);
        Map<String, Object> out = head(p);
        out.put("assets", assets); out.put("liabilities", liabilities); out.put("equity", equity);
        out.put("retainedEarnings", profit);
        out.put("totalAssets", ta); out.put("totalLiabilities", tl); out.put("totalEquity", totalEquity);
        out.put("totalLiabilitiesAndEquity", totalLE);
        out.put("balanced", ta.compareTo(totalLE) == 0);
        return out;
    }

    // ------------------------------------------------------------------ general ledger
    public Map<String, Object> ledger(UUID accountId, LocalDate from, LocalDate to) {
        Map<String, Object> acct = jdbc.queryForList(
            "select id, code, name, name_bn, type from account where id = ?", accountId)
            .stream().findFirst().orElseThrow(() -> new ApiException("Ledger not found"));
        if (to.isBefore(from)) throw new ApiException("'To' date is before 'From' date");

        // opening = year opening + movement from the year's start up to the day before 'from'
        FinancialYear fy = years.findAll().stream()
            .filter(y -> !from.isBefore(y.getStartDate()) && !from.isAfter(y.getEndDate())).findFirst().orElse(null);
        BigDecimal opening = BigDecimal.ZERO;
        LocalDate base = LocalDate.of(1900, 1, 1);
        if (fy != null) {
            base = fy.getStartDate();
            opening = bd(jdbc.queryForObject(
                "select coalesce(sum(debit - credit),0) from opening_balance where account_id = ? and financial_year_id = ?",
                BigDecimal.class, accountId, fy.getId()));
        }
        opening = opening.add(bd(jdbc.queryForObject(
            "select coalesce(sum(jl.debit - jl.credit),0) from journal_line jl join journal_entry je on je.id = jl.journal_id "
          + "where jl.account_id = ? and je.entry_date >= ?::date and je.entry_date < ?::date",
            BigDecimal.class, accountId, base.toString(), from.toString())));

        List<Map<String, Object>> raw = jdbc.queryForList(
            "select je.entry_date, je.entry_no, je.narration, je.source_type, jl.ref_no, jl.debit, jl.credit "
          + "from journal_line jl join journal_entry je on je.id = jl.journal_id "
          + "where jl.account_id = ? and je.entry_date between ?::date and ?::date "
          + "order by je.entry_date, je.created_at, je.entry_no",
            accountId, from.toString(), to.toString());
        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal run = opening, td = BigDecimal.ZERO, tc = BigDecimal.ZERO;
        for (Map<String, Object> r : raw) {
            BigDecimal d = bd(r.get("debit")), c = bd(r.get("credit"));
            run = run.add(d).subtract(c); td = td.add(d); tc = tc.add(c);
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("date", String.valueOf(r.get("entry_date")));
            o.put("entryNo", r.get("entry_no")); o.put("narration", r.get("narration"));
            o.put("sourceType", r.get("source_type")); o.put("refNo", r.get("ref_no"));
            o.put("debit", d); o.put("credit", c); o.put("balance", run);
            rows.add(o);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("account", acct);
        out.put("from", from.toString()); out.put("to", to.toString());
        out.put("openingBalance", opening);
        out.put("rows", rows);
        out.put("totalDebit", td); out.put("totalCredit", tc);
        out.put("closingBalance", run);
        return out;
    }

    /**
     * Every customer's (or supplier's) ledger in one line each: opening, debit, credit and closing for the
     * period, on the same rules as {@link #ledger}. Parties with no balance and no movement are left out.
     * Customers also come in {@code groups}, one per salesperson with subtotals; a customer belongs to its own
     * salesperson, else to the one of its group (as in {@link #dailyDue}), and those with neither come last.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> partySummary(String partyType, LocalDate from, LocalDate to) {
        if (to.isBefore(from)) throw new ApiException("'To' date is before 'From' date");
        String pt = "SUPPLIER".equalsIgnoreCase(partyType) ? "SUPPLIER" : "CUSTOMER";
        FinancialYear fy = years.findAll().stream()
            .filter(y -> !from.isBefore(y.getStartDate()) && !from.isAfter(y.getEndDate())).findFirst().orElse(null);
        String base = (fy == null ? LocalDate.of(1900, 1, 1) : fy.getStartDate()).toString();
        List<Map<String, Object>> raw = jdbc.queryForList("""
            with recursive tree as (
                select id, case when type = 'PARTY' then salesperson_id end as sp from customer where parent_id is null
                union all
                select c.id, case when c.type = 'PARTY' then coalesce(c.salesperson_id, t.sp) end from customer c join tree t on c.parent_id = t.id
            )
            select a.party_id, coalesce(c.mobile, s.mobile) as mobile, g.name as under, g.name_bn as under_bn,
                   e.id as sp_id, e.code as sp_code, e.name as sp_name,
                   coalesce(e.name_bn, (select regexp_replace(h.name_bn, '\\s*\\(.*$', '') from customer h
                                        where h.salesperson_id = e.id and h.name_bn is not null
                                          and exists (select 1 from customer k where k.parent_id = h.id)
                                        order by h.code limit 1)) as sp_name_bn,
                   coalesce(c.code, s.code, a.code) as code, coalesce(c.name, s.name, a.name) as name,
                   coalesce(c.name_bn, s.name_bn, a.name_bn) as name_bn,
                   coalesce(o.amount, 0) + coalesce(m.before, 0) as opening,
                   coalesce(m.debit, 0) as debit, coalesce(m.credit, 0) as credit
            from account a
            left join customer c on a.party_type = 'CUSTOMER' and c.id = a.party_id
            left join supplier s on a.party_type = 'SUPPLIER' and s.id = a.party_id
            left join customer g on g.id = c.parent_id
            left join tree t on t.id = c.id
            left join employee e on e.id = t.sp
            left join (select account_id, sum(debit - credit) as amount from opening_balance
                       where financial_year_id = ?::uuid group by account_id) o on o.account_id = a.id
            left join (select jl.account_id,
                              sum(case when je.entry_date <  ?::date then jl.debit - jl.credit end) as before,
                              sum(case when je.entry_date >= ?::date then jl.debit end) as debit,
                              sum(case when je.entry_date >= ?::date then jl.credit end) as credit
                       from journal_line jl join journal_entry je on je.id = jl.journal_id
                       where je.entry_date between ?::date and ?::date
                       group by jl.account_id) m on m.account_id = a.id
            where a.party_type = ? and a.party_id is not null
            order by name, code
        """, fy == null ? null : fy.getId().toString(), from.toString(), from.toString(), from.toString(), base, to.toString(), pt);
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, Map<String, Object>> bySp = new LinkedHashMap<>();   // salesperson id ("" = none) -> group
        BigDecimal top = BigDecimal.ZERO, td = BigDecimal.ZERO, tc = BigDecimal.ZERO;
        for (Map<String, Object> r : raw) {
            BigDecimal op = bd(r.get("opening")), d = bd(r.get("debit")), c = bd(r.get("credit"));
            if (op.signum() == 0 && d.signum() == 0 && c.signum() == 0) continue;
            top = top.add(op); td = td.add(d); tc = tc.add(c);
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("partyId", r.get("party_id")); o.put("code", r.get("code"));
            o.put("name", r.get("name")); o.put("nameBn", r.get("name_bn"));
            o.put("mobile", r.get("mobile")); o.put("under", r.get("under")); o.put("underBn", r.get("under_bn"));
            o.put("opening", op); o.put("debit", d); o.put("credit", c); o.put("closing", op.add(d).subtract(c));
            rows.add(o);
            if ("CUSTOMER".equals(pt)) {
                Map<String, Object> g = bySp.computeIfAbsent(r.get("sp_id") == null ? "" : r.get("sp_id").toString(), id -> {
                    Map<String, Object> n = new LinkedHashMap<>();
                    n.put("salespersonId", id); n.put("code", r.get("sp_code"));
                    n.put("name", r.get("sp_name")); n.put("nameBn", r.get("sp_name_bn"));
                    n.put("rows", new ArrayList<Map<String, Object>>());
                    for (String f : List.of("opening", "debit", "credit", "closing")) n.put(f, BigDecimal.ZERO);
                    return n;
                });
                ((List<Map<String, Object>>) g.get("rows")).add(o);
                for (String f : List.of("opening", "debit", "credit", "closing")) g.put(f, bd(g.get(f)).add(bd(o.get(f))));
            }
        }
        List<Map<String, Object>> groups = new ArrayList<>(bySp.values());
        groups.sort(Comparator.comparing((Map<String, Object> g) -> (String) g.get("code"), Comparator.nullsLast(Comparator.naturalOrder())));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("partyType", pt);
        out.put("from", from.toString()); out.put("to", to.toString());
        out.put("rows", rows);
        out.put("groups", groups);
        out.put("totals", Map.of("opening", top, "debit", td, "credit", tc, "closing", top.add(td).subtract(tc)));
        return out;
    }

    // ------------------------------------------------------------------ daily due and collection
    /**
     * One day's customer dues per salesperson: previous due + new due - collection = closing due, plus the
     * day's sales. A customer belongs to its own salesperson, else to the one of its group; those with
     * neither share the last row.
     *   New due     what was sold on credit, less goods returned. Money taken with an order is netted
     *               against that order, so a cash sale is sales but neither new due nor collection.
     *   Collection  receipts (less reversed ones), advances on orders, and journal credits.
     *   Sales       value invoiced incl. VAT and transport, after discount, less returns.
     */
    public Map<String, Object> dailyDue(LocalDate day) {
        FinancialYear fy = years.findAll().stream()
            .filter(y -> !day.isBefore(y.getStartDate()) && !day.isAfter(y.getEndDate())).findFirst().orElse(null);
        String d = day.toString(), base = (fy == null ? LocalDate.of(1900, 1, 1) : fy.getStartDate()).toString();
        List<Map<String, Object>> raw = jdbc.queryForList("""
            with recursive tree as (
                select id, case when type = 'PARTY' then salesperson_id end as sp from customer where parent_id is null
                union all
                select c.id, case when c.type = 'PARTY' then coalesce(c.salesperson_id, t.sp) end from customer c join tree t on c.parent_id = t.id
            ), entry as (   -- a reversal counts as the kind of entry it undoes
                select je.id, je.reversal_of is not null as rev, coalesce(o.source_type, je.source_type) as kind,
                       coalesce(dc.so_id, case when o.id is null then je.source_id else o.source_id end) as doc,
                       coalesce(so.customer_id, dc.customer_id, sr.customer_id) as customer_id
                from journal_entry je
                left join journal_entry o on o.id = je.reversal_of
                left join sales_order so on so.id = coalesce(o.source_id, je.source_id)
                left join delivery_challan dc on dc.id = coalesce(o.source_id, je.source_id)
                left join sales_return sr on sr.id = coalesce(o.source_id, je.source_id)
                where je.entry_date = ?::date
            ), net as (
                select a.party_id, e.kind, e.rev, sum(jl.debit - jl.credit) as n
                from entry e join journal_line jl on jl.journal_id = e.id
                join account a on a.id = jl.account_id and a.party_type = 'CUSTOMER'
                group by a.party_id, e.kind, e.rev,
                         case when e.kind in ('SALES_DELIVERY','SALES_INVOICE') and not e.rev then e.doc else e.id end,
                         case when e.kind in ('SALES_DELIVERY','SALES_INVOICE') then 'SALE' else e.kind end
            ), moved as (
                select party_id, sum(n) as n,
                       sum(case when kind = 'RECEIPT' then 0
                                when kind = 'SALES_RETURN' or (rev and kind in ('SALES_DELIVERY','SALES_INVOICE')) then n
                                else greatest(n, 0) end) as new_due
                from net group by party_id
            ), opening as (
                select a.party_id, sum(x.n) as n
                from account a join (
                    select account_id, debit - credit as n from opening_balance where financial_year_id = ?::uuid
                    union all
                    select jl.account_id, jl.debit - jl.credit from journal_line jl join journal_entry je on je.id = jl.journal_id
                    where je.entry_date >= ?::date and je.entry_date < ?::date) x on x.account_id = a.id
                where a.party_type = 'CUSTOMER' group by a.party_id
            ), sold as (
                select e.customer_id, sum(jl.credit - jl.debit) as n
                from entry e join journal_line jl on jl.journal_id = e.id join account a on a.id = jl.account_id
                where e.kind in ('SALES_DELIVERY','SALES_INVOICE','SALES_RETURN') and (a.code in ('4000','4010','4400','2100') or a.trade_discount)
                group by e.customer_id
            )
            select e.id as salesperson_id, e.code, e.name,
                   coalesce(e.name_bn, (select regexp_replace(g.name_bn, '\\s*\\(.*$', '') from customer g
                                        where g.salesperson_id = e.id and g.name_bn is not null
                                          and exists (select 1 from customer k where k.parent_id = g.id)
                                        order by g.code limit 1)) as name_bn,
                   count(*) as customers,
                   coalesce(sum(o.n), 0) as opening, coalesce(sum(m.new_due), 0) as new_due,
                   coalesce(sum(m.new_due - m.n), 0) as collection, coalesce(sum(s.n), 0) as sales
            from tree t
            left join employee e on e.id = t.sp
            left join opening o on o.party_id = t.id
            left join moved m on m.party_id = t.id
            left join sold s on s.customer_id = t.id
            group by e.id, e.code, e.name, e.name_bn
            order by e.code nulls last
        """, d, fy == null ? null : fy.getId().toString(), base, d);

        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal op = BigDecimal.ZERO, nd = BigDecimal.ZERO, col = BigDecimal.ZERO, sale = BigDecimal.ZERO;
        for (Map<String, Object> r : raw) {
            BigDecimal o = bd(r.get("opening")), n = bd(r.get("new_due")), c = bd(r.get("collection")), s = bd(r.get("sales"));
            if (o.signum() == 0 && n.signum() == 0 && c.signum() == 0 && s.signum() == 0) continue;
            op = op.add(o); nd = nd.add(n); col = col.add(c); sale = sale.add(s);
            Map<String, Object> row = dueRow(o, n, c, s);
            row.put("salespersonId", r.get("salesperson_id")); row.put("code", r.get("code"));
            row.put("name", r.get("name")); row.put("nameBn", r.get("name_bn")); row.put("customers", r.get("customers"));
            rows.add(row);
        }
        BigDecimal hardware = bd(jdbc.queryForObject("""
            select coalesce((select sum(l.qty * l.unit_price - l.discount_amt) from dc_line l
                             join delivery_challan dc on dc.id = l.dc_id join product p on p.id = l.product_id
                             where dc.challan_date = ?::date and dc.status <> 'CANCELLED' and p.type = 'HARDWARE' and not p.is_service), 0)
                 - coalesce((select sum(l.qty * l.unit_price) from sales_return_line l
                             join sales_return r on r.id = l.return_id join product p on p.id = l.product_id
                             where r.return_date = ?::date and p.type = 'HARDWARE' and not p.is_service), 0)
        """, BigDecimal.class, d, d));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", d);
        out.put("rows", rows);
        out.put("totals", dueRow(op, nd, col, sale));
        out.put("hardwareSales", hardware);
        return out;
    }

    private static Map<String, Object> dueRow(BigDecimal opening, BigDecimal newDue, BigDecimal collection, BigDecimal sales) {
        BigDecimal diff = newDue.subtract(collection);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("opening", opening); m.put("newDue", newDue); m.put("collection", collection);
        m.put("moreDue", diff.max(BigDecimal.ZERO)); m.put("moreCollection", diff.negate().max(BigDecimal.ZERO));
        m.put("closing", opening.add(diff)); m.put("sales", sales);
        return m;
    }

    // ------------------------------------------------------------------ sales register
    /**
     * Every bill of a period with its items, credit and cash apart. Cash = paid when billed (cash or bank).
     * A bill counts in full on its own date, delivered or not. A challan not yet consolidated has no bill,
     * but the customer already owes it, so it is listed as a credit sale under its challan number.
     * @param mode CREDIT or CASH for one part only; anything else gives both
     */
    public Map<String, Object> salesRegister(LocalDate from, LocalDate to, String mode) { return salesRegister(from, to, mode, null); }

    /** @param customers only the bills of these customers; null = everyone */
    Map<String, Object> salesRegister(LocalDate from, LocalDate to, String mode, java.util.Collection<UUID> customers) {
        String who = customers == null ? null : customers.stream().map(UUID::toString).collect(java.util.stream.Collectors.joining(","));
        if (to.isBefore(from)) throw new ApiException("'To' date is before 'From' date");
        String f = from.toString(), t = to.toString();
        Map<UUID, Map<String, Object>> bills = new LinkedHashMap<>();
        for (Map<String, Object> r : jdbc.queryForList("""
            select d.*, coalesce(u.full_name, u.username) as seller, u.full_name_bn as seller_bn, c.code as customer_code, c.name as customer_name, c.name_bn as customer_name_bn, c.mobile as customer_mobile
            from (select o.id, o.so_no as ref, o.order_date as day, o.created_at, o.customer_id, o.salesperson_id, o.payment_mode as mode,
                         o.transport_and_lifting as transport, o.lifting, o.discount_by,
                         exists (select 1 from so_line l where l.so_id = o.id and l.qty_pending > 0) as pending
                  from sales_order o where o.order_date between ?::date and ?::date and o.status not in ('DRAFT','CANCELLED')
                  union all
                  select dc.id, dc.dc_no, dc.challan_date, dc.created_at, dc.customer_id, dc.salesperson_id, 'CREDIT', 0, null::numeric, dc.discount_by, false
                  from delivery_challan dc where dc.so_id is null and dc.status <> 'CANCELLED' and dc.challan_date between ?::date and ?::date) d
            join customer c on c.id = d.customer_id left join app_user u on u.id = d.salesperson_id
            where (?::text is null or d.customer_id = any(string_to_array(?, ',')::uuid[]))
            order by d.day, d.created_at, d.ref
        """, f, t, f, t, who, who)) {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("id", r.get("id")); b.put("refNo", r.get("ref")); b.put("date", String.valueOf(r.get("day")));
            b.put("customerId", r.get("customer_id")); b.put("customerMobile", r.get("customer_mobile"));
            b.put("customerCode", r.get("customer_code")); b.put("customer", r.get("customer_name")); b.put("customerBn", r.get("customer_name_bn"));
            b.put("salesperson", r.get("seller")); b.put("salespersonBn", r.get("seller_bn"));
            b.put("mode", r.get("mode")); b.put("pending", r.get("pending")); b.put("discountBy", r.get("discount_by"));
            b.put("transport", bd(r.get("transport")));
            b.put("lifting", r.get("lifting"));   // part of transport; null = the two were typed as one amount
            b.put("lines", new ArrayList<Map<String, Object>>());
            bills.put((UUID) r.get("id"), b);
        }
        // items sold as one set (group_no) are listed one by one, services (Pasting) too, as they were entered on the order
        for (Map<String, Object> r : jdbc.queryForList("""
            select x.doc, coalesce(p.full_name, p.name) as name, p.name_bn, p.unit, p.supplier_tag, x.qty,
                   round(x.qty * x.unit_price, 2) as amount, x.discount_amt as discount,
                   -- the part given as a % on the line; the rest is its share of a Taka discount on the bill (split as on the invoice)
                   case when x.discount_pct is null then 0
                        when x.discount_amt - round(x.qty * x.unit_price * x.discount_pct / 100, 2) <= 0.01 then x.discount_amt
                        else round(x.qty * x.unit_price * x.discount_pct / 100, 2) end as line_discount
            from (select l.so_id as doc, l.id, l.line_no as ord, l.product_id, l.qty, l.unit_price, l.discount_amt, l.group_no, l.discount_pct
                  from so_line l join sales_order o on o.id = l.so_id where o.order_date between ?::date and ?::date and o.status <> 'CANCELLED'
                    and (?::text is null or o.customer_id = any(string_to_array(?, ',')::uuid[]))
                  union all
                  select l.dc_id, l.id, 0, l.product_id, l.qty, l.unit_price, l.discount_amt, l.group_no, null
                  from dc_line l join delivery_challan dc on dc.id = l.dc_id where dc.so_id is null and dc.challan_date between ?::date and ?::date
                    and (?::text is null or dc.customer_id = any(string_to_array(?, ',')::uuid[]))) x
            join product p on p.id = x.product_id
            order by x.ord, x.group_no nulls last, name, x.id
        """, f, t, who, who, f, t, who, who)) {
            Map<String, Object> b = bills.get((UUID) r.get("doc"));
            if (b == null) continue;
            BigDecimal qty = bd(r.get("qty")), amount = bd(r.get("amount"));
            Map<String, Object> l = new LinkedHashMap<>();
            l.put("name", r.get("name")); l.put("nameBn", r.get("name_bn")); l.put("unit", r.get("unit"));
            l.put("supplier", r.get("supplier_tag"));
            l.put("qty", qty); l.put("amount", amount); l.put("discount", bd(r.get("discount")));
            l.put("lineDiscount", bd(r.get("line_discount")));
            l.put("rate", qty.signum() == 0 ? amount : amount.divide(qty, 2, java.math.RoundingMode.HALF_UP));
            @SuppressWarnings("unchecked") List<Map<String, Object>> lines = (List<Map<String, Object>>) b.get("lines");
            lines.add(l);
        }
        List<Map<String, Object>> credit = new ArrayList<>(), cash = new ArrayList<>(), all = new ArrayList<>();
        for (Map<String, Object> b : bills.values()) {
            @SuppressWarnings("unchecked") List<Map<String, Object>> lines = (List<Map<String, Object>>) b.get("lines");
            BigDecimal sub = total(lines, "amount"), less = total(lines, "discount");
            b.put("qty", total(lines, "qty")); b.put("subTotal", sub); b.put("discount", less);
            b.put("lineDiscount", total(lines, "lineDiscount"));   // part of discount
            b.put("net", sub.add((BigDecimal) b.get("transport")).subtract(less));
            boolean onCredit = "CREDIT".equals(b.get("mode"));
            if (onCredit ? "CASH".equalsIgnoreCase(mode) : "CREDIT".equalsIgnoreCase(mode)) continue;
            (onCredit ? credit : cash).add(b);
            all.add(b);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", f); out.put("to", t);
        out.put("credit", registerPart(credit)); out.put("cash", registerPart(cash));
        Map<String, Object> grand = registerPart(all);
        grand.remove("bills");
        out.put("total", grand);
        return out;
    }

    /** The register's credit and cash bills as one list, by date and bill number. */
    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> billsInOrder(Map<String, Object> register) {
        List<Map<String, Object>> bills = new ArrayList<>();
        for (String part : List.of("credit", "cash")) bills.addAll((List<Map<String, Object>>) ((Map<String, Object>) register.get(part)).get("bills"));
        bills.sort(java.util.Comparator.comparing((Map<String, Object> b) -> (String) b.get("date")).thenComparing(b -> String.valueOf(b.get("refNo"))));
        return bills;
    }

    /** One line per bill with a running total: the sales register's bills and amounts, without the items. */
    public Map<String, Object> salesLedger(LocalDate from, LocalDate to, String mode) {
        Map<String, Object> reg = salesRegister(from, to, mode);
        List<Map<String, Object>> bills = billsInOrder(reg);
        BigDecimal run = BigDecimal.ZERO;
        Map<String, BigDecimal> sums = new LinkedHashMap<>();
        for (String m : List.of("CASH", "BANK", "CREDIT")) sums.put(m, BigDecimal.ZERO);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> b : bills) {
            BigDecimal net = (BigDecimal) b.get("net");
            run = run.add(net);
            sums.merge(String.valueOf(b.get("mode")), net, BigDecimal::add);
            Map<String, Object> o = new LinkedHashMap<>();
            for (String k : List.of("id", "date", "refNo", "customer", "customerBn", "salesperson", "salespersonBn", "mode")) o.put(k, b.get(k));
            o.put("amount", net); o.put("running", run);
            rows.add(o);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", reg.get("from")); out.put("to", reg.get("to"));
        out.put("rows", rows); out.put("sums", sums); out.put("total", run);
        return out;
    }

    private static BigDecimal total(List<Map<String, Object>> rows, String key) {
        return rows.stream().map(r -> (BigDecimal) r.get(key)).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static Map<String, Object> registerPart(List<Map<String, Object>> bills) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("count", bills.size());
        for (String k : List.of("qty", "subTotal", "transport", "discount", "net")) m.put(k, total(bills, k));
        m.put("bills", bills);
        return m;
    }

    // ------------------------------------------------------------------ party aging
    /**
     * Receivable (CUSTOMER) / payable (SUPPLIER) aging as of a date, bill-wise: each bill's amount still
     * open on that date (settlements dated after it don't count), bucketed by days past its due date:
     * 0-30, 31-60, 61-90, 90+. Unallocated receipts / payments / credit notes are "unapplied" (advance);
     * total = open bills - unapplied = the party ledger balance.
     */
    public Map<String, Object> aging(String partyType, LocalDate asOf) {
        boolean cust = !"SUPPLIER".equalsIgnoreCase(partyType);
        String pt = cust ? "CUSTOMER" : "SUPPLIER";
        List<Map<String, Object>> items = jdbc.queryForList("""
            select i.account_id, i.kind, i.due_date,
                   i.amount - coalesce((select sum(x.amount) from bill_allocation x
                                        join party_item o on o.id = case when x.bill_id = i.id then x.credit_id else x.bill_id end
                                        where (x.bill_id = i.id or x.credit_id = i.id) and o.doc_date <= ?::date), 0) as open_amount
            from party_item i
            where i.party_type = ? and i.doc_date <= ?::date
        """, asOf.toString(), pt, asOf.toString());
        Map<UUID, BigDecimal[]> byAccount = new LinkedHashMap<>();   // current, 31-60, 61-90, 90+, unapplied
        for (Map<String, Object> it : items) {
            BigDecimal open = bd(it.get("open_amount"));
            if (open.signum() <= 0) continue;
            BigDecimal[] b = byAccount.computeIfAbsent((UUID) it.get("account_id"),
                k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
            if ("CREDIT".equals(it.get("kind"))) { b[4] = b[4].add(open); continue; }
            long late = Math.max(0, ChronoUnit.DAYS.between(((java.sql.Date) it.get("due_date")).toLocalDate(), asOf));
            int k = late <= 30 ? 0 : late <= 60 ? 1 : late <= 90 ? 2 : 3;
            b[k] = b[k].add(open);
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal[] tot = {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
        BigDecimal totBalance = BigDecimal.ZERO;
        for (Map<String, Object> party : jdbc.queryForList(
                "select id, code, name, name_bn from account where party_type = ? order by code", pt)) {
            UUID id = (UUID) party.get("id");
            BigDecimal[] b = byAccount.get(id);
            if (b == null) continue;
            BigDecimal bal = b[0].add(b[1]).add(b[2]).add(b[3]).subtract(b[4]);
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("accountId", id); o.put("code", party.get("code"));
            o.put("name", party.get("name")); o.put("nameBn", party.get("name_bn"));
            o.put("current", b[0]); o.put("d31_60", b[1]); o.put("d61_90", b[2]); o.put("over90", b[3]);
            o.put("unapplied", b[4]); o.put("total", bal);
            rows.add(o);
            for (int i = 0; i < 5; i++) tot[i] = tot[i].add(b[i]);
            totBalance = totBalance.add(bal);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("partyType", pt); out.put("asOf", asOf.toString());
        out.put("rows", rows);
        out.put("totals", Map.of("current", tot[0], "d31_60", tot[1], "d61_90", tot[2], "over90", tot[3],
            "unapplied", tot[4], "total", totBalance));
        return out;
    }

    /** Book balance of one ledger (debit-positive) on a date: year opening + movement from the year start. */
    public BigDecimal balanceAsOf(UUID accountId, LocalDate asOf) {
        FinancialYear fy = years.findAll().stream()
            .filter(y -> !asOf.isBefore(y.getStartDate()) && !asOf.isAfter(y.getEndDate())).findFirst().orElse(null);
        LocalDate base = fy == null ? LocalDate.of(1900, 1, 1) : fy.getStartDate();
        BigDecimal opening = fy == null ? BigDecimal.ZERO : bd(jdbc.queryForObject(
            "select coalesce(sum(debit - credit),0) from opening_balance where account_id = ? and financial_year_id = ?",
            BigDecimal.class, accountId, fy.getId()));
        return opening.add(bd(jdbc.queryForObject(
            "select coalesce(sum(jl.debit - jl.credit),0) from journal_line jl join journal_entry je on je.id = jl.journal_id "
          + "where jl.account_id = ? and je.entry_date between ?::date and ?::date",
            BigDecimal.class, accountId, base.toString(), asOf.toString())));
    }

    /**
     * Trade discount (Sales Discount 4010 and the salespeople's own discount ledgers) given in a period, by the salesperson on the order or challan.
     * Read from the postings, so returns (and reclassified old sales) are netted in.
     */
    public Map<String, Object> discountBySalesperson(java.time.LocalDate from, java.time.LocalDate to) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            with d as (
              select jl.debit - jl.credit as amount,
                     coalesce(so.salesperson_id, dc.salesperson_id, rso.salesperson_id) as user_id,
                     coalesce(so.id, dc.so_id, sr.so_id) as so_id, dc.id as dc_id
              from journal_line jl
              join journal_entry je on je.id = jl.journal_id
              join account a on a.id = jl.account_id and (a.code = '4010' or a.trade_discount)
              left join sales_order so on so.id = je.source_id
              left join delivery_challan dc on dc.id = je.source_id
              left join sales_return sr on sr.id = je.source_id
              left join sales_order rso on rso.id = sr.so_id
              where je.entry_date between ? and ?
                and (a.code = '4010' or coalesce(so.id, dc.id, sr.id) is not null)   -- a hand-made journal on a person's ledger is no sale
            )
            select d.user_id, u.username, u.full_name, u.full_name_bn,
                   sum(d.amount) as discount,
                   count(distinct coalesce(d.so_id, d.dc_id)) as documents
            from d left join app_user u on u.id = d.user_id
            group by d.user_id, u.username, u.full_name, u.full_name_bn
            having sum(d.amount) <> 0
            order by sum(d.amount) desc
        """, from, to);
        java.math.BigDecimal total = rows.stream().map(r -> (java.math.BigDecimal) r.get("discount"))
            .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("from", from.toString()); out.put("to", to.toString()); out.put("rows", rows); out.put("total", total);
        return out;
    }
}
