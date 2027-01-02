package com.mim.erp.accounting;

import com.mim.erp.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Bill wise details: every bill still open on a date with the payments made against it, party by party under
 * its group. Same rule as the aging report: a settlement counts from the later of its two document dates.
 */
@Service
public class BillWiseReportService {

    private final JdbcTemplate jdbc;

    public BillWiseReportService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    private record Item(UUID id, UUID accountId, boolean bill, String docNo, String ref, LocalDate date, LocalDate due, BigDecimal amount, UUID openingBillId) {}
    private record Match(UUID creditId, BigDecimal amount) {}

    /**
     * Each party's lines are its open bills, then its advances (payments not set against a bill). Bills already
     * paid in full are one "settled" figure, equal on both sides, so the party's debit and credit are everything
     * billed and paid up to the date and the balance is the party's ledger balance.
     * balance is positive when it is owed: by us to a supplier (Cr), by a customer to us (Dr).
     * @param partyId one supplier / customer, or null for all that have something open
     * @param groupId one supplier group / customer group, or null for all
     */
    public Map<String, Object> billWise(String partyType, LocalDate asOf, UUID partyId, UUID groupId) {
        String pt = partyType == null ? "" : partyType.toUpperCase();
        if (!pt.equals("SUPPLIER") && !pt.equals("CUSTOMER")) throw new ApiException("Party type must be CUSTOMER or SUPPLIER");
        boolean supplier = pt.equals("SUPPLIER");
        String day = asOf.toString();

        Map<UUID, Item> items = new LinkedHashMap<>();
        Map<UUID, List<Item>> byAccount = new HashMap<>();
        jdbc.query("""
            select i.id, i.account_id, i.kind, coalesce(b.bill_no, i.doc_no) as doc_no,
                   coalesce(nullif(trim(b.supplier_invoice_no), ''), b.bill_no, o.ref_no, i.doc_no) as ref, i.doc_date, i.due_date, i.amount, i.opening_bill_id
            from party_item i left join opening_bill o on o.id = i.opening_bill_id left join supplier_bill b on i.source_type = 'SUPPLIER_BILL' and b.id = i.source_id
            where i.party_type = ? and i.doc_date <= ?::date and (?::uuid is null or i.party_id = ?::uuid)
            order by i.doc_date, i.created_at, i.doc_no
        """, rs -> {
            Item i = new Item(rs.getObject("id", UUID.class), rs.getObject("account_id", UUID.class), "BILL".equals(rs.getString("kind")),
                rs.getString("doc_no"), rs.getString("ref"), rs.getObject("doc_date", LocalDate.class), rs.getObject("due_date", LocalDate.class),
                rs.getBigDecimal("amount"), rs.getObject("opening_bill_id", UUID.class));
            items.put(i.id(), i);
            byAccount.computeIfAbsent(i.accountId(), k -> new ArrayList<>()).add(i);
        }, pt, day, str(partyId), str(partyId));

        Map<UUID, List<Match>> paid = new HashMap<>();       // bill -> what was set against it
        Map<UUID, BigDecimal> used = new HashMap<>();        // credit -> how much of it is set against bills
        jdbc.query("""
            select x.bill_id, x.credit_id, sum(x.amount) as amount
            from bill_allocation x join party_item b on b.id = x.bill_id join party_item c on c.id = x.credit_id
            where b.party_type = ? and b.doc_date <= ?::date and c.doc_date <= ?::date
            group by x.bill_id, x.credit_id, c.doc_date, c.created_at order by c.doc_date, c.created_at
        """, rs -> {
            UUID credit = rs.getObject("credit_id", UUID.class);
            BigDecimal n = rs.getBigDecimal("amount");
            paid.computeIfAbsent(rs.getObject("bill_id", UUID.class), k -> new ArrayList<>()).add(new Match(credit, n));
            used.merge(credit, n, BigDecimal::add);
        }, pt, day, day);

        // old software's bill -> what it had received on it; the item itself holds only what was still open
        Map<UUID, List<Map<String, Object>>> before = new HashMap<>();
        if (!supplier) jdbc.query("""
            select r.opening_bill_id, r.receipt_no, r.receipt_date, r.amount, b.bill_no from opening_bill_receipt r join opening_bill b on b.id = r.opening_bill_id
            order by r.receipt_date nulls first, r.receipt_no
        """, rs -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("docNo", rs.getString("receipt_no")); m.put("ref", rs.getString("bill_no"));
            m.put("date", rs.getString("receipt_date")); m.put("amount", rs.getBigDecimal("amount"));
            before.computeIfAbsent(rs.getObject("opening_bill_id", UUID.class), k -> new ArrayList<>()).add(m);
        });

        String parties = supplier
            ? "select a.id as account_id, p.id as party_id, p.code, p.name, p.name_bn, g.id as group_id, g.name as group_name, g.name_bn as group_name_bn "
              + "from account a join supplier p on p.id = a.party_id left join supplier_group g on g.id = p.group_id where a.party_type = 'SUPPLIER'"
            : "select a.id as account_id, p.id as party_id, p.code, p.name, p.name_bn, g.id as group_id, g.name as group_name, g.name_bn as group_name_bn "
              + "from account a join customer p on p.id = a.party_id left join customer g on g.id = p.parent_id where a.party_type = 'CUSTOMER'";
        Map<String, Map<String, Object>> groups = new LinkedHashMap<>();
        BigDecimal[] grand = zeros();
        int count = 0;
        for (Map<String, Object> p : jdbc.queryForList(parties
                + " and (?::uuid is null or p.id = ?::uuid) and (?::uuid is null or g.id = ?::uuid) order by g.name nulls last, g.id, p.name, p.code",
                str(partyId), str(partyId), str(groupId), str(groupId))) {
            List<Item> own = byAccount.getOrDefault((UUID) p.get("account_id"), List.of());
            BigDecimal billed = BigDecimal.ZERO, credited = BigDecimal.ZERO, settled = BigDecimal.ZERO;
            List<Map<String, Object>> bills = new ArrayList<>(), advances = new ArrayList<>();
            for (Item i : own) {
                if (!i.bill()) {
                    credited = credited.add(i.amount());
                    BigDecimal left = i.amount().subtract(used.getOrDefault(i.id(), BigDecimal.ZERO));
                    if (left.signum() > 0) advances.add(line(i.docNo(), null, i.date(), left));
                    continue;
                }
                billed = billed.add(i.amount());
                List<Match> matches = paid.getOrDefault(i.id(), List.of());
                BigDecimal cleared = matches.stream().map(Match::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
                BigDecimal open = i.amount().subtract(cleared);
                if (open.signum() <= 0) { settled = settled.add(i.amount()); continue; }
                List<Map<String, Object>> payments = new ArrayList<>(i.openingBillId() == null ? List.of() : before.getOrDefault(i.openingBillId(), List.of()));
                BigDecimal earlier = payments.stream().map(m -> (BigDecimal) m.get("amount")).reduce(BigDecimal.ZERO, BigDecimal::add);
                billed = billed.add(earlier); credited = credited.add(earlier); cleared = cleared.add(earlier);
                Map<String, Object> b = line(i.docNo(), i.ref(), i.date(), i.amount().add(earlier));
                b.put("dueDate", i.due().toString());
                b.put("overdueDays", Math.max(0, ChronoUnit.DAYS.between(i.due(), asOf)));
                for (Match m : matches) {
                    Item c = items.get(m.creditId());
                    payments.add(line(c.docNo(), i.docNo(), c.date(), m.amount()));
                }
                b.put("payments", payments);
                b.put("paid", cleared); b.put("balance", open);
                bills.add(b);
            }
            if (bills.isEmpty() && advances.isEmpty() && (partyId == null || own.isEmpty())) continue;

            Map<String, Object> o = new LinkedHashMap<>();
            o.put("partyId", p.get("party_id")); o.put("code", p.get("code")); o.put("name", p.get("name")); o.put("nameBn", p.get("name_bn"));
            o.put("bills", bills); o.put("advances", advances); o.put("settled", settled);
            totals(o, billed, credited);
            Map<String, Object> g = groups.computeIfAbsent(String.valueOf(p.get("group_id")), k -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", p.get("group_name")); m.put("nameBn", p.get("group_name_bn"));
                m.put("parties", new ArrayList<Map<String, Object>>()); m.put("sum", zeros());
                return m;
            });
            partiesOf(g).add(o);
            for (BigDecimal[] s : List.of((BigDecimal[]) g.get("sum"), grand)) { s[0] = s[0].add(billed); s[1] = s[1].add(credited); }
            count++;
        }
        for (Map<String, Object> g : groups.values()) {
            BigDecimal[] s = (BigDecimal[]) g.remove("sum");
            totals(g, s[0], s[1]);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("partyType", pt); out.put("asOf", day); out.put("parties", count);
        out.put("groups", new ArrayList<>(groups.values()));
        totals(out, grand[0], grand[1]);
        return out;
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> partiesOf(Map<String, Object> group) { return (List<Map<String, Object>>) group.get("parties"); }

    private static String str(UUID id) { return id == null ? null : id.toString(); }
    private static BigDecimal[] zeros() { return new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO}; }

    private static void totals(Map<String, Object> o, BigDecimal billed, BigDecimal paid) {
        o.put("billed", billed); o.put("paid", paid); o.put("balance", billed.subtract(paid));
    }

    private static Map<String, Object> line(String docNo, String ref, LocalDate date, BigDecimal amount) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("docNo", docNo); m.put("ref", ref); m.put("date", date.toString()); m.put("amount", amount);
        return m;
    }
}
