package com.mim.erp.accounting;

import com.mim.erp.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/**
 * Unpaid bills of the old software under a customer's opening balance. They never post anything: their open
 * amounts together can only be a part of the opening balance, so the books and the customer's due stay as they are.
 */
@Service
public class OpeningBillService {

    private final JdbcTemplate jdbc;
    private final BillService bills;

    public OpeningBillService(JdbcTemplate jdbc, BillService bills) { this.jdbc = jdbc; this.bills = bills; }

    /** Money the old software had received on the bill; number and date may be unknown. */
    public record Receipt(String no, LocalDate date, BigDecimal amount) {}
    public record Form(String billNo, String refNo, LocalDate billDate, LocalDate dueDate, BigDecimal amount, List<Receipt> receipts) {}
    /** One line of a file: the customer by code. */
    public record ImportLine(String customerCode, Form bill) {}

    /** The opening balance the bills belong to. {@code amount} is negative for an advance. */
    private record Opening(UUID accountId, UUID yearId, LocalDate start, BigDecimal amount) {}

    private static final String OPENING_ROWS = """
        select distinct on (ob.account_id) ob.account_id, ob.financial_year_id, fy.start_date, ob.debit - ob.credit as amount, a.party_id
        from opening_balance ob join account a on a.id = ob.account_id and a.party_type = 'CUSTOMER'
        join financial_year fy on fy.id = ob.financial_year_id
        where ob.debit - ob.credit <> 0 and not exists (select 1 from financial_year p where p.status = 'CLOSED' and p.end_date < fy.start_date)
        """;
    private static final String NEWEST_YEAR = " order by ob.account_id, fy.start_date desc";

    /** Every customer with an opening due: how much of it has a bill number. */
    public List<Map<String, Object>> parties() {
        return jdbc.queryForList("select c.id as party_id, c.code, c.name, c.name_bn, o.amount as opening, coalesce(b.n, 0) as bills, coalesce(b.open, 0) as entered, o.amount - coalesce(b.open, 0) as rest from ("
            + OPENING_ROWS + NEWEST_YEAR + """
            ) o join customer c on c.id = o.party_id
            left join (select x.account_id, x.financial_year_id, count(*) as n, sum(x.amount - coalesce((select sum(r.amount) from opening_bill_receipt r where r.opening_bill_id = x.id), 0)) as open
                       from opening_bill x group by 1, 2) b on b.account_id = o.account_id and b.financial_year_id = o.financial_year_id
            where o.amount > 0 order by c.name, c.code
            """);
    }

    public Map<String, Object> party(UUID customerId) {
        Opening o = opening(customerId, false);
        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal entered = BigDecimal.ZERO;
        for (Map<String, Object> b : jdbc.queryForList("""
                select b.id, b.bill_no, b.ref_no, b.bill_date, b.due_date, b.amount,
                       coalesce((select sum(x.amount) from bill_allocation x join party_item i on i.id = x.bill_id where i.opening_bill_id = b.id), 0) as received_now
                from opening_bill b where b.account_id = ? and b.financial_year_id = ? order by b.bill_date, b.bill_no
                """, o.accountId(), o.yearId())) {
            List<Map<String, Object>> receipts = jdbc.queryForList("select receipt_no as no, receipt_date as date, amount from opening_bill_receipt where opening_bill_id = ? order by receipt_date nulls first, receipt_no", b.get("id"));
            BigDecimal before = receipts.stream().map(r -> (BigDecimal) r.get("amount")).reduce(BigDecimal.ZERO, BigDecimal::add), open = ((BigDecimal) b.get("amount")).subtract(before);
            entered = entered.add(open);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", b.get("id")); m.put("billNo", b.get("bill_no")); m.put("refNo", b.get("ref_no"));
            m.put("billDate", b.get("bill_date").toString()); m.put("dueDate", b.get("due_date").toString()); m.put("amount", b.get("amount"));
            m.put("receivedBefore", before); m.put("receivedNow", b.get("received_now")); m.put("open", open.subtract((BigDecimal) b.get("received_now")));
            m.put("receipts", receipts.stream().map(r -> { Map<String, Object> x = new LinkedHashMap<>(r); x.put("date", r.get("date") == null ? null : r.get("date").toString()); return x; }).toList());
            rows.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("start", o.start().toString()); out.put("opening", o.amount()); out.put("entered", entered); out.put("rest", o.amount().subtract(entered)); out.put("bills", rows);
        return out;
    }

    @Transactional
    public UUID add(UUID customerId, Form f) {
        Opening o = opening(customerId, true);
        UUID id = insert(o, f);
        settle(o);
        return id;
    }

    /** All or nothing. */
    @Transactional
    public int load(List<ImportLine> lines) {
        Map<String, Opening> parties = new LinkedHashMap<>();
        for (ImportLine l : lines) {
            Opening o = parties.computeIfAbsent(l.customerCode(), code -> opening(jdbc.queryForList("select id from customer where code = ?", UUID.class, code)
                .stream().findFirst().orElseThrow(() -> new ApiException("Customer not found: " + code)), true));
            insert(o, l.bill());
        }
        parties.values().forEach(this::settle);
        return lines.size();
    }

    @Transactional
    public void change(UUID id, Form f) {
        Opening o = openingOf(id);
        Form x = checked(o, f, id);
        BigDecimal now = receivedNow(id);
        if (open(x).compareTo(now) < 0) throw new ApiException(now.toPlainString() + " was already received on this bill here. The open amount cannot be less.");
        jdbc.update("update opening_bill set bill_no = ?, ref_no = ?, bill_date = ?, due_date = ?, amount = ? where id = ?", x.billNo(), x.refNo(), x.billDate(), x.dueDate(), x.amount(), id);
        jdbc.update("delete from opening_bill_receipt where opening_bill_id = ?", id);
        receipts(id, x);
        settle(o);
    }

    @Transactional
    public void remove(UUID id) {
        Opening o = openingOf(id);
        if (receivedNow(id).signum() > 0) throw new ApiException("Money was already received on this bill here. It cannot be deleted.");
        jdbc.update("delete from opening_bill where id = ?", id);
        settle(o);
    }

    // ------------------------------------------------------------------ helpers
    /** The row is locked for a change, so two people cannot fill the same opening balance twice. */
    private Opening opening(UUID customerId, boolean change) {
        Opening o = jdbc.query(OPENING_ROWS + " and a.party_id = ?" + NEWEST_YEAR, (r, n) -> new Opening(r.getObject("account_id", UUID.class),
            r.getObject("financial_year_id", UUID.class), r.getObject("start_date", LocalDate.class), r.getBigDecimal("amount")), customerId)
            .stream().findFirst().orElseThrow(() -> new ApiException("This customer has no opening balance"));
        if (o.amount().signum() < 0) throw new ApiException("This customer's opening balance is an advance, not a due");
        if (change) jdbc.queryForList("select id from opening_balance where account_id = ? and financial_year_id = ? for update", o.accountId(), o.yearId());
        return o;
    }

    private Opening openingOf(UUID billId) {
        UUID customer = jdbc.queryForList("select a.party_id from opening_bill b join account a on a.id = b.account_id where b.id = ?", UUID.class, billId)
            .stream().findFirst().orElseThrow(() -> new ApiException("Bill not found"));
        return opening(customer, true);
    }

    private BigDecimal receivedNow(UUID billId) {
        return jdbc.queryForObject("select coalesce(sum(x.amount), 0) from bill_allocation x join party_item i on i.id = x.bill_id where i.opening_bill_id = ?", BigDecimal.class, billId);
    }

    private static BigDecimal open(Form f) { return f.amount().subtract(f.receipts().stream().map(Receipt::amount).reduce(BigDecimal.ZERO, BigDecimal::add)); }
    private static String text(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    private Form checked(Opening o, Form f, UUID self) {
        String no = text(f.billNo());
        if (no == null) throw new ApiException("Bill number is required");
        if (no.length() > 40) throw new ApiException("Bill number is too long");
        if (f.billDate() == null) throw new ApiException("Bill date is required");
        if (!f.billDate().isBefore(o.start())) throw new ApiException("Bill " + no + ": an old bill is from before " + com.mim.erp.common.PdfKit.date(o.start()));
        if (f.amount() == null || f.amount().signum() <= 0) throw new ApiException("Bill " + no + ": enter the amount");
        LocalDate due = f.dueDate() == null ? f.billDate() : f.dueDate();
        if (due.isBefore(f.billDate())) throw new ApiException("Bill " + no + ": due date is before the bill date");
        List<Receipt> receipts = (f.receipts() == null ? List.<Receipt>of() : f.receipts()).stream().filter(r -> r.amount() != null && r.amount().signum() != 0).toList();
        if (receipts.stream().anyMatch(r -> r.amount().signum() < 0)) throw new ApiException("Bill " + no + ": a receipt cannot be less than zero");
        Form x = new Form(no, text(f.refNo()), f.billDate(), due, f.amount(), receipts);
        if (open(x).signum() <= 0) throw new ApiException("Bill " + no + " is fully paid. Only unpaid bills are entered here.");
        if (!jdbc.queryForList("select id from opening_bill where account_id = ? and financial_year_id = ? and lower(bill_no) = lower(?) and id is distinct from ?::uuid",
                o.accountId(), o.yearId(), no, self == null ? null : self.toString()).isEmpty())
            throw new ApiException("Bill " + no + " is already entered for this customer");
        return x;
    }

    private UUID insert(Opening o, Form f) {
        Form x = checked(o, f, null);
        UUID id = UUID.randomUUID();
        jdbc.update("insert into opening_bill (id, account_id, financial_year_id, bill_no, ref_no, bill_date, due_date, amount) values (?,?,?,?,?,?,?,?)",
            id, o.accountId(), o.yearId(), x.billNo(), x.refNo(), x.billDate(), x.dueDate(), x.amount());
        receipts(id, x);
        return id;
    }

    private void receipts(UUID id, Form f) {
        for (Receipt r : f.receipts()) jdbc.update("insert into opening_bill_receipt (opening_bill_id, receipt_no, receipt_date, amount) values (?,?,?,?)", id, text(r.no()), r.date(), r.amount());
    }

    private void settle(Opening o) {
        bills.checkOldBills(o.yearId(), o.accountId(), o.amount());
        bills.syncOpenings(o.accountId());
    }
}
