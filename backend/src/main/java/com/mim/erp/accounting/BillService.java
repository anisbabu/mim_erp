package com.mim.erp.accounting;

import com.mim.erp.common.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/**
 * Bill-wise party sub-ledger (Tally "bill-wise details" / Odoo reconciliation).
 *
 * Every journal line on a customer or supplier ledger becomes a {@code party_item}:
 *   BILL   - raises what the party owes / is owed: customer debit (invoice, bounced cheque),
 *            supplier credit (GRN);
 *   CREDIT - settles it: customer credit (receipt, credit note), supplier debit (payment).
 * Opening balances entered for a year (not carried forward by a year close) become OPENING items.
 *
 * A new item is matched oldest-first against the open items on the other side (by bill date), unless
 * the caller then sets the allocation itself ({@link #allocate}). Whatever a credit does not settle is
 * an advance / on-account amount. Reversals and cheque bounces are matched against the entry they
 * undo, so the bills that entry paid open again.
 *
 * Money taken for a cash / bank sale ({@link #SALE_CASH}) pays that sale only: until the goods go out it waits as
 * that order's advance, and is never matched automatically to another bill of the customer.
 *
 * Invariant: party ledger balance = open bills - open credits.
 */
@Service
@Order(100)
public class BillService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BillService.class);

    /** Item i is the money a cash / bank order took when it was saved (not a reversal of a delivery). */
    private static final String SALE_CASH = "(i.kind = 'CREDIT' and i.source_type = 'SALES_DELIVERY' and exists ("
        + "select 1 from journal_entry je where je.id = i.journal_id and je.reversal_of is null))";

    /** Sales invoice number of a day-end challan's bill (item i); null for every other item. */
    private static final String DAY_END_BILL = "(select so.so_no from delivery_challan d join sales_order so on so.id = d.so_id"
        + " where i.source_type = 'SALES_DELIVERY' and d.id = i.source_id)";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final org.springframework.beans.factory.ObjectProvider<PartyListener> listeners;

    public BillService(JdbcTemplate jdbc, TransactionTemplate tx,
                       org.springframework.beans.factory.ObjectProvider<PartyListener> listeners) {
        this.jdbc = jdbc; this.tx = tx; this.listeners = listeners;
    }

    /** Told when a party's bills or their matching change (e.g. so a PO can close once its bills are paid). */
    public interface PartyListener { void partyChanged(String partyType, UUID partyId); }

    /** partyType and partyId null = every party (after a rebuild). */
    private void notifyParty(String partyType, UUID partyId) {
        listeners.orderedStream().forEach(l -> l.partyChanged(partyType, partyId));
    }

    private void notifyItem(UUID itemId) {
        jdbc.queryForList("select party_type, party_id from party_item where id = ?", itemId)
            .forEach(r -> notifyParty((String) r.get("party_type"), (UUID) r.get("party_id")));
    }

    public record Alloc(UUID billId, BigDecimal amount) {}

    // ------------------------------------------------------------------ startup backfill
    /** First start after V72: build the items from the books already posted. */
    @Override
    public void run(ApplicationArguments args) {
        Integer items = jdbc.queryForObject("select count(*) from party_item", Integer.class);
        if (items != null && items > 0) return;
        Integer lines = jdbc.queryForObject(
            "select (select count(*) from journal_line where party_id is not null)"
          + " + (select count(*) from opening_balance ob join account a on a.id = ob.account_id where a.party_type is not null)",
            Integer.class);
        if (lines == null || lines == 0) return;
        int n = tx.execute(s -> rebuild());
        log.info("Bill-wise party items built from existing books: {}", n);
    }

    /**
     * Throw away every item and allocation and rebuild them from the books in date order, each settled
     * oldest-first, then put the hand-picked matches back. Returns the item count.
     */
    @Transactional
    public int rebuild() {
        // remember hand-picked matches by what the items come from (journal or opening + ledger), not their ids
        List<Map<String, Object>> manual = jdbc.queryForList("""
            select b.journal_id as bj, b.opening_id as bo, b.opening_bill_id as bb, b.account_id as acc, c.journal_id as cj, c.opening_id as co, x.amount
            from bill_allocation x join party_item b on b.id = x.bill_id join party_item c on c.id = x.credit_id
            where x.manual order by x.created_at
        """);
        List<Map<String, Object>> held = jdbc.queryForList(
            "select journal_id, opening_id, opening_bill_id, account_id, kind from party_item where hold_auto");
        jdbc.update("delete from bill_allocation");
        jdbc.update("delete from party_item");
        syncOpenings();
        List<UUID> journals = jdbc.queryForList("""
            select je.id from journal_entry je
            where exists (select 1 from journal_line jl join account a on a.id = jl.account_id
                          where jl.journal_id = je.id and a.party_type is not null)
            order by je.entry_date, je.created_at, je.entry_no
        """, UUID.class);
        for (UUID j : journals) onPosted(j);
        restoreManual(manual, held);
        notifyParty(null, null);
        Integer n = jdbc.queryForObject("select count(*) from party_item", Integer.class);
        return n == null ? 0 : n;
    }

    /**
     * Re-apply hand-picked matches after a rebuild: the automatic matches of the items involved are undone,
     * the manual ones linked again (capped at what is open), and any credit freed on the way is settled
     * oldest-first once more. Items the user unmatched stay out of automatic matching.
     */
    private void restoreManual(List<Map<String, Object>> manual, List<Map<String, Object>> held) {
        record Pair(UUID bill, UUID credit, BigDecimal amount) {}
        List<Pair> pairs = new ArrayList<>();
        for (Map<String, Object> m : manual) {
            UUID b = findItem((UUID) m.get("bj"), (UUID) m.get("bo"), (UUID) m.get("bb"), (UUID) m.get("acc"), "BILL");
            UUID c = findItem((UUID) m.get("cj"), (UUID) m.get("co"), null, (UUID) m.get("acc"), "CREDIT");
            if (b != null && c != null) pairs.add(new Pair(b, c, bd(m.get("amount"))));
        }
        Set<UUID> holds = new LinkedHashSet<>();
        for (Map<String, Object> h : held) {
            UUID id = findItem((UUID) h.get("journal_id"), (UUID) h.get("opening_id"), (UUID) h.get("opening_bill_id"), (UUID) h.get("account_id"), (String) h.get("kind"));
            if (id != null) holds.add(id);
        }
        if (pairs.isEmpty() && holds.isEmpty()) return;
        Set<UUID> involved = new LinkedHashSet<>(), freed = new LinkedHashSet<>();
        for (Pair p : pairs) { involved.add(p.bill()); involved.add(p.credit()); }
        involved.addAll(holds);
        for (UUID id : involved) {
            jdbc.queryForList("select case when bill_id = ? then credit_id else bill_id end from bill_allocation where bill_id = ? or credit_id = ?",
                UUID.class, id, id, id).forEach(freed::add);
            release(id);
        }
        for (UUID id : holds) jdbc.update("update party_item set hold_auto = true where id = ?", id);
        for (Pair p : pairs) {
            BigDecimal take = p.amount().min(open(p.bill())).min(open(p.credit()));
            if (take.signum() > 0) link(p.bill(), p.credit(), take, true);
        }
        freed.removeAll(involved);
        for (UUID id : freed) fifo(id);
    }

    private UUID findItem(UUID journalId, UUID openingId, UUID openingBillId, UUID accountId, String kind) {
        List<UUID> r = journalId != null
            ? jdbc.queryForList("select id from party_item where journal_id = ? and account_id = ? and kind = ? order by amount desc limit 1",
                UUID.class, journalId, accountId, kind)
            : jdbc.queryForList("select id from party_item where opening_id = ? and account_id = ? and kind = ? and opening_bill_id is not distinct from ?::uuid limit 1",
                UUID.class, openingId, accountId, kind, openingBillId == null ? null : openingBillId.toString());
        return r.isEmpty() ? null : r.get(0);
    }

    // ------------------------------------------------------------------ posting hook
    /** Printed reference of the document behind a journal: SO no, GRN no, voucher no, credit note no. */
    public String docNoFor(String sourceType, UUID sourceId) {
        if (sourceType == null || sourceId == null) return null;
        if ("SALES_DELIVERY".equals(sourceType)) {   // an order (SO_FIRST) or a challan (DC_FIRST)
            List<String> r = jdbc.queryForList("""
                select coalesce((select so_no from sales_order where id = ?), (select dc_no from delivery_challan where id = ?))
            """, String.class, sourceId, sourceId);
            return r.isEmpty() ? null : r.get(0);
        }
        String sql = switch (sourceType) {
            case "SALES_INVOICE" -> "select so_no from sales_order where id = ?";
            case "GRN" -> "select coalesce(bill_no || ' / ' || grn_no, grn_no) from goods_receipt where id = ?";
            case "SUPPLIER_BILL" -> "select coalesce(supplier_invoice_no || ' / ' || bill_no, bill_no) from supplier_bill where id = ?";
            case "PURCHASE_RETURN" -> "select coalesce(debit_note_no, return_no) from purchase_return where id = ?";
            case "RECEIPT", "PAYMENT" -> "select coalesce(voucher_no, payment_no) from payment where id = ?";
            case "SALES_RETURN" -> "select coalesce(credit_note_no, return_no) from sales_return where id = ?";
            case "CHEQUE_BOUNCE" -> "select 'BOUNCE ' || cheque_no from cheque where id = ?";
            case "CHEQUE_CHARGE" -> "select 'BANK CHARGE ' || cheque_no from cheque where id = ?";
            default -> null;
        };
        if (sql == null) return null;
        List<String> r = jdbc.queryForList(sql, String.class, sourceId);
        return r.isEmpty() ? null : r.get(0);
    }

    /** Called by the posting engine after a journal is saved: one item per party-ledger line, then matched. */
    public void onPosted(UUID journalId) {
        Map<String, Object> je = jdbc.queryForMap(
            "select id, entry_no, entry_date, source_type, source_id, reversal_of from journal_entry where id = ?", journalId);
        List<Map<String, Object>> lines = jdbc.queryForList("""
            select jl.account_id, a.party_type, a.party_id, jl.debit, jl.credit, jl.ref_no,
                   coalesce(c.credit_days, s.credit_days) as credit_days
            from journal_line jl join account a on a.id = jl.account_id
            left join customer c on a.party_type = 'CUSTOMER' and c.id = a.party_id
            left join supplier s on a.party_type = 'SUPPLIER' and s.id = a.party_id
            where jl.journal_id = ? and a.party_type is not null
        """, journalId);
        if (lines.isEmpty()) return;

        LocalDate date = ((java.sql.Date) je.get("entry_date")).toLocalDate();
        String sourceType = (String) je.get("source_type");
        UUID sourceId = (UUID) je.get("source_id");
        String sourceDoc = docNoFor(sourceType, sourceId);   // lines posted before V71 carry no ref_no
        // a goods receipt carries the supplier's own due date
        String dueSql = "GRN".equals(sourceType) ? "select due_date from goods_receipt where id = ?"
            : "SUPPLIER_BILL".equals(sourceType) ? "select due_date from supplier_bill where id = ?" : null;
        LocalDate grnDue = dueSql != null && sourceId != null
            ? jdbc.queryForList(dueSql, java.sql.Date.class, sourceId)
                .stream().filter(Objects::nonNull).map(java.sql.Date::toLocalDate).findFirst().orElse(null)
            : null;
        List<UUID> created = new ArrayList<>();
        for (Map<String, Object> l : lines) {
            String pt = (String) l.get("party_type");
            BigDecimal net = bd(l.get("debit")).subtract(bd(l.get("credit")));
            if (net.signum() == 0) continue;
            boolean debit = net.signum() > 0;
            String kind = ("CUSTOMER".equals(pt) == debit) ? "BILL" : "CREDIT";
            int days = "BILL".equals(kind) && l.get("credit_days") != null ? ((Number) l.get("credit_days")).intValue() : 0;
            String docNo = l.get("ref_no") != null ? (String) l.get("ref_no")
                : sourceDoc != null ? sourceDoc : (String) je.get("entry_no");
            LocalDate due = "BILL".equals(kind) && grnDue != null ? grnDue : date.plusDays(Math.max(0, days));
            created.add(insertItem(pt, (UUID) l.get("party_id"), (UUID) l.get("account_id"), kind, sourceType, sourceId,
                journalId, null, docNo, date, due, net.abs()));
        }

        UUID orig = linkedOriginal(je);
        // Settle the same order first: a credit note against its order's bills, a delivery against the
        // advance its cash order took, a cash invoice against its challans' bills.
        UUID order = sourceId == null ? null
            : "SALES_RETURN".equals(sourceType)
                ? jdbc.queryForList("select so_id from sales_return where id = ?", UUID.class, sourceId).stream().findFirst().orElse(null)
            : "SALES_DELIVERY".equals(sourceType) || "SALES_INVOICE".equals(sourceType) ? sourceId : null;
        Set<UUID> prefer = new HashSet<>();
        if (order != null) {
            prefer.add(order);
            prefer.addAll(jdbc.queryForList("select id from delivery_challan where so_id = ?", UUID.class, order));
        }
        if ("PURCHASE_RETURN".equals(sourceType) && sourceId != null) {  // a debit note settles its own receipt's bill first
            prefer.addAll(jdbc.queryForList("select grn_id from purchase_return where id = ?", UUID.class, sourceId));
            prefer.addAll(jdbc.queryForList(
                "select bl.bill_id from purchase_return r join supplier_bill_line bl on bl.grn_id = r.grn_id"
              + " join supplier_bill b on b.id = bl.bill_id and b.status = 'POSTED' where r.id = ?", UUID.class, sourceId));
        }
        for (UUID item : created) {
            if (orig != null) matchOriginal(item, orig);
            if (!prefer.isEmpty()) matchSource(item, prefer);
            fifo(item);
        }
        lines.stream().map(l -> Arrays.asList(l.get("party_type"), l.get("party_id"))).distinct()
            .forEach(k -> notifyParty((String) k.get(0), (UUID) k.get(1)));
    }

    /** The supplier's bill no. / due date were keyed or corrected on a GRN: carry them onto its open bill. */
    public void retagGrn(UUID grnId) {
        jdbc.update("""
            update party_item pi set doc_no = ?, due_date = coalesce(g.due_date, pi.due_date)
            from goods_receipt g where g.id = ? and pi.source_type = 'GRN' and pi.source_id = g.id and pi.kind = 'BILL'
        """, docNoFor("GRN", grnId), grnId);
    }

    /** The entry this one undoes: a reversal's original, or the receipt of a bounced cheque. */
    private UUID linkedOriginal(Map<String, Object> je) {
        if (je.get("reversal_of") != null) return (UUID) je.get("reversal_of");
        if ("CHEQUE_BOUNCE".equals(je.get("source_type")) && je.get("source_id") != null) {
            List<UUID> r = jdbc.queryForList("""
                select e.id from cheque c join journal_entry e on e.source_type = 'RECEIPT' and e.source_id = c.payment_id
                where c.id = ? order by e.created_at desc limit 1
            """, UUID.class, je.get("source_id"));
            return r.isEmpty() ? null : r.get(0);
        }
        return null;
    }

    /** Undo the original's matching: free its items, then settle them against this one. */
    private void matchOriginal(UUID itemId, UUID origJournal) {
        Map<String, Object> it = item(itemId);
        String other = "BILL".equals(it.get("kind")) ? "CREDIT" : "BILL";
        List<UUID> origItems = jdbc.queryForList(
            "select id from party_item where journal_id = ? and account_id = ? and kind = ? order by created_at",
            UUID.class, origJournal, it.get("account_id"), other);
        for (UUID o : origItems) {
            release(o);
            BigDecimal take = open(itemId).min(open(o));
            if (take.signum() > 0) link(itemId, o, take);
        }
    }

    // ------------------------------------------------------------------ allocation
    /** Settle an item oldest-first (by bill date) against the open items on the other side. */
    public void fifo(UUID itemId) {
        if (Boolean.TRUE.equals(jdbc.queryForObject("select i.hold_auto or " + SALE_CASH + " from party_item i where i.id = ?", Boolean.class, itemId))) return;
        Map<String, Object> it = item(itemId);
        String other = "BILL".equals(it.get("kind")) ? "CREDIT" : "BILL";
        BigDecimal left = open(itemId);
        if (left.signum() <= 0) return;
        for (Map<String, Object> o : openItems((UUID) it.get("account_id"), other)) {
            if (left.signum() <= 0) break;
            if (Boolean.TRUE.equals(o.get("sale_cash"))) continue;
            UUID oid = (UUID) o.get("id");
            if (oid.equals(itemId)) continue;
            BigDecimal take = left.min(bd(o.get("open_amount")));
            if (take.signum() <= 0) continue;
            link(itemId, oid, take);
            left = left.subtract(take);
        }
    }

    /**
     * Replace the automatic matching of a journal's credit with the bills the user picked.
     * Whatever is left over stays on the party as an advance (on account).
     */
    @Transactional
    public void allocate(UUID journalId, List<Alloc> picks) {
        UUID credit = itemOf(journalId);
        if (credit == null) throw new ApiException("This voucher has no party line to allocate");
        Map<String, Object> c = item(credit);
        release(credit);
        BigDecimal left = bd(c.get("amount"));
        for (Alloc a : picks) {
            if (a.amount() == null || a.amount().signum() == 0) continue;
            if (a.amount().signum() < 0) throw new ApiException("Allocated amounts must be positive");
            Map<String, Object> b = jdbc.queryForList("select * from party_item where id = ?", a.billId())
                .stream().findFirst().orElseThrow(() -> new ApiException("Bill not found"));
            if (!b.get("account_id").equals(c.get("account_id")) || b.get("kind").equals(c.get("kind")))
                throw new ApiException("Bill " + b.get("doc_no") + " does not belong to this party");
            BigDecimal open = open(a.billId());
            if (a.amount().compareTo(open) > 0)
                throw new ApiException("Bill " + b.get("doc_no") + " has only " + open + " open");
            if (a.amount().compareTo(left) > 0)
                throw new ApiException("Allocations exceed the voucher amount " + c.get("amount"));
            link(credit, a.billId(), a.amount(), true);
            left = left.subtract(a.amount());
        }
        notifyItem(credit);
    }

    /**
     * Match an open credit (advance, unapplied receipt / payment, credit note) against open bills of the same
     * party by hand. Adds to what is already matched; amounts are capped by what is open on both sides.
     */
    @Transactional
    public Map<String, Object> match(UUID creditId, List<Alloc> picks) {
        Map<String, Object> c = jdbc.queryForList("select * from party_item where id = ? for update", creditId)
            .stream().findFirst().orElseThrow(() -> new ApiException("Advance not found"));
        if (!"CREDIT".equals(c.get("kind"))) throw new ApiException("Pick an advance / credit to match from");
        if (picks == null || picks.isEmpty()) throw new ApiException("Enter an amount against at least one bill");
        BigDecimal left = open(creditId), total = BigDecimal.ZERO;
        for (Alloc a : picks) {
            if (a.amount() == null || a.amount().signum() == 0) continue;
            if (a.amount().signum() < 0) throw new ApiException("Matched amounts must be positive");
            Map<String, Object> b = jdbc.queryForList("select * from party_item where id = ? for update", a.billId())
                .stream().findFirst().orElseThrow(() -> new ApiException("Bill not found"));
            if (!b.get("account_id").equals(c.get("account_id")) || !"BILL".equals(b.get("kind")))
                throw new ApiException("Bill " + b.get("doc_no") + " does not belong to this party");
            BigDecimal open = open(a.billId());
            if (a.amount().compareTo(open) > 0)
                throw new ApiException("Bill " + b.get("doc_no") + " has only " + open + " open");
            if (a.amount().compareTo(left) > 0)
                throw new ApiException("Only " + open(creditId) + " of " + c.get("doc_no") + " is unmatched");
            link(creditId, a.billId(), a.amount(), true);
            left = left.subtract(a.amount());
            total = total.add(a.amount());
        }
        if (total.signum() == 0) throw new ApiException("Enter an amount against at least one bill");
        notifyItem(creditId);
        return Map.of("matched", total, "left", left);
    }

    /**
     * Undo every match of one item (bill or credit). Both sides become open again; the item itself is held out
     * of automatic matching (also across a rebuild) until matched by hand, so a wrong match stays corrected.
     */
    @Transactional
    public Map<String, Object> unmatch(UUID itemId) {
        if (jdbc.queryForList("select id from party_item where id = ? for update", UUID.class, itemId).isEmpty())
            throw new ApiException("Item not found");
        int n = jdbc.update("delete from bill_allocation where bill_id = ? or credit_id = ?", itemId, itemId);
        jdbc.update("update party_item set hold_auto = true where id = ?", itemId);
        notifyItem(itemId);
        return Map.of("released", n);
    }

    /** Settle an item against the open items of one source document (e.g. the order a return is against). */
    private void matchSource(UUID itemId, Set<UUID> sourceIds) {
        Map<String, Object> it = item(itemId);
        String other = "BILL".equals(it.get("kind")) ? "CREDIT" : "BILL";
        for (Map<String, Object> o : openItems((UUID) it.get("account_id"), other)) {
            if (!sourceIds.contains(o.get("source_id"))) continue;
            BigDecimal take = open(itemId).min(bd(o.get("open_amount")));
            if (take.signum() > 0) link(itemId, (UUID) o.get("id"), take);
        }
    }

    // ------------------------------------------------------------------ opening balances
    /**
     * Keep OPENING items in step with entered opening balances. Only openings typed in for a year count:
     * those a year close carried forward are already in the books as the earlier year's items.
     */
    @Transactional
    public void syncOpenings() { syncOpenings(null); }

    /** What an opening balance should stand for: bills of the old software by their number, and the rest (key null) as "OPENING". */
    private record Wanted(String docNo, LocalDate date, LocalDate due, BigDecimal amount) {}

    /** @param account one party ledger, or null for all */
    void syncOpenings(UUID account) {
        String only = account == null ? null : account.toString();
        List<Map<String, Object>> rows = jdbc.queryForList("""
            select ob.id, ob.account_id, ob.financial_year_id, ob.debit - ob.credit as net, a.party_type, a.party_id, fy.start_date
            from opening_balance ob
            join account a on a.id = ob.account_id and a.party_type is not null
            join financial_year fy on fy.id = ob.financial_year_id
            where ob.debit - ob.credit <> 0 and (?::uuid is null or ob.account_id = ?::uuid)
              and not exists (select 1 from financial_year p where p.status = 'CLOSED' and p.end_date < fy.start_date)
        """, only, only);
        Map<List<Object>, List<Map<String, Object>>> old = new HashMap<>();
        for (Map<String, Object> b : jdbc.queryForList("""
                select b.id, b.account_id, b.financial_year_id, b.bill_no, b.bill_date, b.due_date,
                       b.amount - coalesce((select sum(r.amount) from opening_bill_receipt r where r.opening_bill_id = b.id), 0) as open_amount
                from opening_bill b where (?::uuid is null or b.account_id = ?::uuid) order by b.bill_date, b.bill_no
                """, only, only))
            old.computeIfAbsent(List.of(b.get("account_id"), b.get("financial_year_id")), k -> new ArrayList<>()).add(b);

        Set<UUID> keep = new HashSet<>();
        for (Map<String, Object> r : rows) {
            BigDecimal net = bd(r.get("net"));
            String kind = ("CUSTOMER".equals(r.get("party_type")) == (net.signum() > 0)) ? "BILL" : "CREDIT";
            LocalDate start = ((java.sql.Date) r.get("start_date")).toLocalDate();
            Map<UUID, Wanted> wanted = new LinkedHashMap<>();
            BigDecimal rest = net.abs();
            List<Map<String, Object>> bills = "BILL".equals(kind) ? old.getOrDefault(List.of(r.get("account_id"), r.get("financial_year_id")), List.of()) : List.of();
            BigDecimal sum = bills.stream().map(b -> bd(b.get("open_amount"))).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (sum.compareTo(rest) <= 0) {
                for (Map<String, Object> b : bills)
                    wanted.put((UUID) b.get("id"), new Wanted((String) b.get("bill_no"), ((java.sql.Date) b.get("bill_date")).toLocalDate(), ((java.sql.Date) b.get("due_date")).toLocalDate(), bd(b.get("open_amount"))));
                rest = rest.subtract(sum);
            } else log.warn("Old bills of ledger {} are more than its opening balance; kept as one opening item", r.get("account_id"));
            if (rest.signum() > 0) wanted.put(null, new Wanted("OPENING", start, start, rest));
            keep.addAll(syncOpening(r, kind, wanted));
        }
        for (UUID s : jdbc.queryForList("select id from party_item where source_type = 'OPENING' and (?::uuid is null or account_id = ?::uuid)", UUID.class, only, only))
            if (!keep.contains(s)) jdbc.update("delete from party_item where id = ?", s);
    }

    /** Items already right, or that can take the new amount, stay with their receipts; only the others are made new. */
    private List<UUID> syncOpening(Map<String, Object> r, String kind, Map<UUID, Wanted> wanted) {
        UUID obId = (UUID) r.get("id");
        List<UUID> keep = new ArrayList<>(), settle = new ArrayList<>();
        Map<UUID, Wanted> missing = new LinkedHashMap<>(wanted);
        for (Map<String, Object> i : jdbc.queryForList("select id, kind, amount, opening_bill_id from party_item where opening_id = ?", obId)) {
            UUID id = (UUID) i.get("id"), bill = (UUID) i.get("opening_bill_id");
            Wanted w = missing.get(bill);
            BigDecimal amount = bd(i.get("amount"));
            if (w == null || !kind.equals(i.get("kind")) || amount.subtract(open(id)).compareTo(w.amount()) > 0) {
                jdbc.update("delete from party_item where id = ?", id);
                continue;
            }
            jdbc.update("update party_item set doc_no = ?, doc_date = ?, due_date = ?, amount = ? where id = ? and (doc_no, doc_date, due_date, amount) is distinct from (?::varchar, ?::date, ?::date, ?::numeric)",
                w.docNo(), w.date(), w.due(), w.amount(), id, w.docNo(), w.date(), w.due(), w.amount());
            if (amount.compareTo(w.amount()) < 0) settle.add(id);
            missing.remove(bill);
            keep.add(id);
        }
        missing.forEach((bill, w) -> {
            UUID id = insertItem((String) r.get("party_type"), (UUID) r.get("party_id"), (UUID) r.get("account_id"), kind, "OPENING", obId, null, obId, w.docNo(), w.date(), w.due(), w.amount());
            if (bill != null) jdbc.update("update party_item set opening_bill_id = ? where id = ?", bill, id);
            keep.add(id); settle.add(id);
        });
        settle.forEach(this::fifo);
        return keep;
    }

    /** The old bills of a customer can only be a part of the opening balance. */
    void checkOldBills(UUID yearId, UUID accountId, BigDecimal opening) {
        BigDecimal sum = jdbc.queryForObject("""
            select coalesce(sum(b.amount - coalesce((select sum(r.amount) from opening_bill_receipt r where r.opening_bill_id = b.id), 0)), 0)
            from opening_bill b where b.account_id = ? and b.financial_year_id = ?
        """, BigDecimal.class, accountId, yearId);
        if (sum != null && sum.signum() > 0 && sum.compareTo(opening) > 0) {
            String name = jdbc.queryForObject("select name from account where id = ?", String.class, accountId);
            throw new ApiException(name + ": the old bills come to " + sum.toPlainString() + ", more than the opening balance " + opening.toPlainString());
        }
    }

    /**
     * Money from a customer goes against the bill numbers the user picked. Money without a bill is taken only when
     * the user says it is an advance, or when nothing is open.
     */
    public void mustChooseBills(UUID customerId, BigDecimal settles, List<Alloc> picks, boolean onAccount) {
        if (onAccount) return;
        BigDecimal open = bd(openItems("CUSTOMER", customerId).get("billTotal"));
        if (open.signum() <= 0) return;
        BigDecimal picked = picks == null ? BigDecimal.ZERO : picks.stream().map(a -> bd(a.amount())).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (picked.signum() == 0) throw new ApiException("Choose the bill number this money is for, or tick \"Advance, no bill\"");
        if (picked.compareTo(settles) < 0)
            throw new ApiException(settles.subtract(picked).toPlainString() + " is not set against a bill. Choose another bill, or tick \"Advance, no bill\"");
    }

    // ------------------------------------------------------------------ reads
    /** Open bills (oldest bill date first) and unallocated credits / advances of one party. */
    public Map<String, Object> openItems(String partyType, UUID partyId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            select i.id, i.kind, i.source_type, coalesce(%s || ' / ' || i.doc_no, i.doc_no) as doc_no, i.doc_date, i.due_date, i.amount, i.hold_auto,
                   i.amount - coalesce((select sum(x.amount) from bill_allocation x where x.bill_id = i.id or x.credit_id = i.id), 0) as open_amount
            from party_item i
            where i.party_type = ? and i.party_id = ?
            order by i.doc_date, i.due_date, i.created_at
        """.formatted(DAY_END_BILL), partyType, partyId);
        List<Map<String, Object>> bills = new ArrayList<>(), credits = new ArrayList<>(), matched = new ArrayList<>();
        BigDecimal billTotal = BigDecimal.ZERO, creditTotal = BigDecimal.ZERO;
        for (Map<String, Object> r : rows) {
            BigDecimal open = bd(r.get("open_amount"));
            if (open.signum() <= 0) {   // fully matched credits, so a wrong match can be undone
                if ("CREDIT".equals(r.get("kind"))) matched.add(Map.of("id", r.get("id"), "sourceType", r.get("source_type"),
                    "docNo", String.valueOf(r.get("doc_no")), "docDate", String.valueOf(r.get("doc_date")), "amount", r.get("amount")));
                continue;
            }
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", r.get("id")); o.put("sourceType", r.get("source_type")); o.put("docNo", r.get("doc_no"));
            o.put("docDate", String.valueOf(r.get("doc_date"))); o.put("dueDate", String.valueOf(r.get("due_date")));
            o.put("amount", r.get("amount")); o.put("open", open);
            o.put("status", open.compareTo(bd(r.get("amount"))) == 0 ? "OPEN" : "PART");
            o.put("held", Boolean.TRUE.equals(r.get("hold_auto")));
            if ("BILL".equals(r.get("kind"))) { bills.add(o); billTotal = billTotal.add(open); }
            else { credits.add(o); creditTotal = creditTotal.add(open); }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        java.util.Collections.reverse(matched);
        out.put("bills", bills); out.put("advances", credits); out.put("matched", matched.subList(0, Math.min(30, matched.size())));
        out.put("billTotal", billTotal); out.put("advanceTotal", creditTotal);
        out.put("balance", billTotal.subtract(creditTotal));
        return out;
    }

    /** Bills of one party settled by a journal's credit (for printing the voucher). */
    public List<Map<String, Object>> allocationsOf(UUID journalId) {
        UUID credit = itemOf(journalId);
        if (credit == null) return List.of();
        List<Map<String, Object>> rows = jdbc.queryForList("""
            select coalesce(%s, i.doc_no) as doc_no, i.doc_date, i.amount as bill_amount, x.amount,
                   (select coalesce(sum(a2.amount), 0) from bill_allocation a2 where a2.bill_id = i.id) as bill_paid
            from bill_allocation x join party_item i on i.id = case when x.credit_id = ? then x.bill_id else x.credit_id end
            where x.credit_id = ? or x.bill_id = ?
            order by i.doc_date, i.due_date
        """.formatted(DAY_END_BILL), credit, credit, credit);
        rows.forEach(r -> r.put("doc_no", com.mim.erp.common.PdfKit.docNo((String) r.get("doc_no"))));   // as on the printed bill
        return rows;
    }

    /**
     * The app user who made the actual sale this journal's receipt settles — the same source the
     * sales invoice PDF shows (sales_order.salesperson_id, or delivery_challan.salesperson_id for a
     * DC_FIRST challan-only sale) — never the customer's generically assigned employee rep. Null
     * when this receipt settles no specific sale (e.g. a pure advance with no bill picked).
     */
    public Map<String, Object> saleSalespersonOf(UUID journalId) {
        UUID credit = itemOf(journalId);
        if (credit == null) return null;
        List<Map<String, Object>> r = jdbc.queryForList("""
            select u.full_name, u.full_name_bn, u.mobile
            from bill_allocation x
            join party_item b on b.id = case when x.credit_id = ? then x.bill_id else x.credit_id end
            left join sales_order so on b.source_type in ('SALES_DELIVERY', 'SALES_INVOICE') and so.id = b.source_id
            left join delivery_challan dc on b.source_type = 'SALES_DELIVERY' and dc.id = b.source_id
            left join app_user u on u.id = coalesce(so.salesperson_id, dc.salesperson_id)
            where (x.credit_id = ? or x.bill_id = ?) and u.id is not null
            order by b.doc_date, b.due_date
            limit 1
        """, credit, credit, credit);
        return r.isEmpty() ? null : r.get(0);
    }

    // ------------------------------------------------------------------ helpers
    private UUID insertItem(String pt, UUID partyId, UUID accountId, String kind, String sourceType, UUID sourceId,
                            UUID journalId, UUID openingId, String docNo, LocalDate docDate, LocalDate dueDate, BigDecimal amount) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
            insert into party_item (id, party_type, party_id, account_id, kind, source_type, source_id, journal_id,
                                    opening_id, doc_no, doc_date, due_date, amount)
            values (?,?,?,?,?,?,?,?,?,?,?,?,?)
        """, id, pt, partyId, accountId, kind, sourceType, sourceId, journalId, openingId, docNo, docDate, dueDate, amount);
        return id;
    }

    private UUID itemOf(UUID journalId) {
        List<UUID> r = jdbc.queryForList(
            "select id from party_item where journal_id = ? order by amount desc limit 1", UUID.class, journalId);
        return r.isEmpty() ? null : r.get(0);
    }

    private Map<String, Object> item(UUID id) {
        return jdbc.queryForMap("select * from party_item where id = ?", id);
    }

    private BigDecimal open(UUID id) {
        return bd(jdbc.queryForObject("""
            select i.amount - coalesce((select sum(x.amount) from bill_allocation x where x.bill_id = i.id or x.credit_id = i.id), 0)
            from party_item i where i.id = ?
        """, BigDecimal.class, id));
    }

    private List<Map<String, Object>> openItems(UUID accountId, String kind) {
        return jdbc.queryForList("""
            select * from (
              select i.id, i.source_id, i.due_date, i.doc_date, i.created_at, %s as sale_cash,
                     i.amount - coalesce((select sum(x.amount) from bill_allocation x where x.bill_id = i.id or x.credit_id = i.id), 0) as open_amount
              from party_item i where i.account_id = ? and i.kind = ? and not i.hold_auto
            ) t where open_amount > 0
            order by doc_date, due_date, created_at
        """.formatted(SALE_CASH), accountId, kind);
    }

    private void release(UUID itemId) {
        jdbc.update("delete from bill_allocation where bill_id = ? or credit_id = ?", itemId, itemId);
    }

    /** Link two items of opposite kinds; argument order does not matter. */
    private void link(UUID a, UUID b, BigDecimal amount) { link(a, b, amount, false); }

    private void link(UUID a, UUID b, BigDecimal amount, boolean manual) {
        boolean aBill = "BILL".equals(jdbc.queryForObject("select kind from party_item where id = ?", String.class, a));
        jdbc.update("insert into bill_allocation (bill_id, credit_id, amount, created_by, manual) values (?,?,?,?,?)",
            aBill ? a : b, aBill ? b : a, amount, currentUser(), manual);
    }

    private static String currentUser() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a != null && a.getPrincipal() instanceof com.mim.erp.auth.AuthPrincipal p ? p.username() : "system";
    }

    private static BigDecimal bd(Object o) {
        return o == null ? BigDecimal.ZERO : o instanceof BigDecimal b ? b : new BigDecimal(o.toString());
    }
}
