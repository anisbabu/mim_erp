package com.mim.erp.accounting;

import com.mim.erp.accounting.AccountingService.Leg;
import com.mim.erp.common.ApiException;
import com.mim.erp.common.DocNumberService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Cash movements:
 *   payment OUT to supplier  — settle AP:  Dr Accounts Payable / Cr Cash
 *   payment IN from customer — settle AR:  Dr Cash / Cr Accounts Receivable
 */
@Service
public class CashService {

    private final PaymentRepository payments;
    private final AccountRepository accounts;
    private final AccountingService accounting;
    private final LedgerService ledgers;
    private final DocNumberService docNo;

    private final JdbcTemplate jdbc;
    private final BillService bills;

    public CashService(PaymentRepository payments,
                       AccountRepository accounts, AccountingService accounting,
                       LedgerService ledgers, DocNumberService docNo, JdbcTemplate jdbc,
                       BillService bills) {
        this.payments = payments; this.accounts = accounts;
        this.accounting = accounting; this.ledgers = ledgers; this.docNo = docNo; this.jdbc = jdbc; this.bills = bills;
    }

    /** Discount allowed to a customer (expense) / received from a supplier (income). */
    static final String DISCOUNT_ALLOWED = "5500", DISCOUNT_RECEIVED = "4300";

    /** One receipt / payment voucher as entered on the screen. */
    public record VoucherRequest(String direction, String partyType, UUID partyId, LocalDate date,
                                 BigDecimal amount, BigDecimal discount, String method, String cashAccount,
                                 String bankAccountNo, String bankBranch, String reference, String note,
                                 List<BillService.Alloc> allocations,
                                 BigDecimal ait, BigDecimal vds) {}   // tax deducted at source (AIT / VAT)

    /**
     * Receipt voucher (IN):  Dr Cash/Bank amount, Dr Discount Allowed discount / Cr Customer amount + discount.
     * Payment voucher (OUT): Dr Supplier amount + discount / Cr Cash/Bank amount, Cr Discount Received discount.
     * No bills picked = settle the oldest bills first; bills picked = only those, the rest stays as advance.
     * Cash goes to Cash (1000); bank goes to the chosen bank ledger, else the default bank, else Bank (1010).
     */
    @Transactional
    public Payment voucher(VoucherRequest r) { return voucher(r, false); }

    /** @param onAccount what is not set against a picked bill stays an advance, also when no bill is picked at all */
    private Payment voucher(VoucherRequest r, boolean onAccount) {
        boolean bank = "BANK".equals(r.method());
        String account = resolveAccount(r.method(), r.cashAccount());
        // the account number comes from the Bank accounts list; one typed in (older screens) still wins
        String accNo = r.bankAccountNo() != null && !r.bankAccountNo().isBlank() ? r.bankAccountNo().trim() : bankAccountNo(account);
        LocalDate date = r.date() == null ? LocalDate.now() : r.date();
        if (date.isAfter(LocalDate.now())) throw new ApiException("A voucher can't be dated in the future");
        Payment p = post(r.direction(), r.partyType(), r.partyId(), date, r.amount(), r.discount(), r.method(),
            r.note(), account, bank ? accNo : null,
            bank && r.bankBranch() != null && !r.bankBranch().isBlank() ? r.bankBranch().trim() : null,
            r.reference() == null || r.reference().isBlank() ? null : r.reference().trim(), r.ait(), r.vds());
        if (onAccount || r.allocations() != null && !r.allocations().isEmpty()) {
            UUID journal = jdbc.queryForObject(
                "select id from journal_entry where source_id = ? and source_type in ('RECEIPT','PAYMENT')", UUID.class, p.getId());
            bills.allocate(journal, r.allocations() == null ? List.of() : r.allocations());
        }
        return p;
    }

    /**
     * A customer receipt from the Receipts page: the user picks the bills, or says it is an advance.
     * The money goes to main Cash or the bank; {@code shopId} is the shop that took it, or null.
     */
    @Transactional
    public Payment receipt(VoucherRequest r, UUID shopId, boolean onAccount) {
        BigDecimal settles = java.util.stream.Stream.of(r.amount(), r.discount(), r.ait(), r.vds()).filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        bills.mustChooseBills(r.partyId(), settles, r.allocations(), onAccount);
        Payment p = voucher(r, onAccount);
        if (shopId == null) return p;
        p.setShopId(shopId);
        return payments.save(p);
    }

    /** Cash -> 1000. Bank with a chosen ledger -> that ledger. Bank with none chosen -> the default
     *  deposit bank, else 1010. Shared by receipts/payments (above) and point-of-sale (SalesService). */
    public String resolveAccount(String method, String ledgerCode) {
        if (!"BANK".equals(method)) return "1000";
        if (ledgerCode != null && !ledgerCode.isBlank()) return bankLedger(ledgerCode.trim());
        return accounts.findFirstByDefaultDepositTrue().map(Account::getCode).orElse("1010");
    }

    /** A ledger on the Bank accounts list (an overdraft too), or an old-style plain asset ledger. */
    private String bankLedger(String code) {
        Account a = accounts.findByCode(code).orElseThrow(() -> new ApiException("Unknown bank ledger " + code));
        if (!a.isActive()) throw new ApiException(a.getName() + " is inactive - pick another bank");
        Integer listed = jdbc.queryForObject("select count(*) from bank_account where account_id = ?", Integer.class, a.getId());
        boolean ok = (listed != null && listed > 0) || ("ASSET".equals(a.getType()) && a.getPartyType() == null);
        if (!ok) throw new ApiException("Pick a bank account");
        return a.getCode();
    }

    /** The account number kept on the Bank accounts list for a ledger, for vouchers that used to ask for it. */
    public String bankAccountNo(String ledgerCode) {
        if (ledgerCode == null || ledgerCode.isBlank()) return null;
        return jdbc.query("select b.account_no from bank_account b join account a on a.id = b.account_id where a.code = ?",
            rs -> rs.next() ? rs.getString(1) : null, ledgerCode.trim());
    }

    /** Old entry point (no date / discount / allocation): today, settled oldest-first. */
    @Transactional
    public Payment record(String direction, String partyType, UUID partyId,
                          BigDecimal amount, String method, String note,
                          String bankAccountNo, String bankBranch) {
        return voucher(new VoucherRequest(direction, partyType, partyId, null, amount, null, method, null,
            bankAccountNo, bankBranch, null, note, null, null, null));
    }

    public boolean isCustomerReceipt(UUID paymentId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "select exists(select 1 from payment where id = ? and direction = 'IN' and party_type = 'CUSTOMER')", Boolean.class, paymentId));
    }

    /** Past receipts (IN) or payments (OUT), newest first, with the party's name. */
    public List<Map<String, Object>> list(String direction, int limit) {
        if (!"IN".equals(direction) && !"OUT".equals(direction)) throw new ApiException("Direction must be IN or OUT");
        return jdbc.queryForList("""
            select p.id, p.payment_no, p.voucher_no, p.discount, p.ait, p.vds, p.reference, p.direction, p.party_type, p.party_id, p.amount, p.method, p.note, p.payment_date, p.bank_account_no, p.bank_branch,
                   coalesce(c.code, s.code) as party_code,
                   coalesce(c.name, s.name) as party_name,
                   coalesce(c.name_bn, s.name_bn) as party_name_bn, sh.name as shop_name, sh.name_bn as shop_name_bn
            from payment p
            left join shop sh on sh.id = p.shop_id
            left join customer c on p.party_type = 'CUSTOMER' and c.id = p.party_id
            left join supplier s on p.party_type = 'SUPPLIER' and s.id = p.party_id
            where p.direction = ?
            order by p.payment_date desc, p.created_at desc
            limit ?
        """, direction, Math.max(1, Math.min(limit, 1000)));
    }

    /** Receipt / payment voucher slip: party, money ledger, bills settled, balance now. */
    public byte[] voucherPdf(UUID paymentId, boolean bn) {
        return voucherPdf(paymentId, bn, false);
    }

    /** {@code anis}: print the blue "Anis style" branded slip instead of the classic green one. */
    public byte[] voucherPdf(UUID paymentId, boolean bn, boolean anis) {
        Slip s = slip(paymentId);
        return s.branded()
            ? MoneyReceiptPdf.render(s.voucher(), s.allocs(), s.balance(), bn, anis)
            : VoucherPdf.render(s.voucher(), s.allocs(), s.balance(), bn);
    }

    /** The "Anis style" money receipt as a PNG picture, for sending in a chat. */
    public byte[] voucherImage(UUID paymentId, boolean bn) {
        Slip s = slip(paymentId);
        if (!s.branded()) throw new ApiException("Only a customer receipt or supplier payment has a picture");
        return ReceiptCardPdf.image(s.voucher(), s.allocs(), bn);
    }

    /** What a printed voucher shows. */
    private record Slip(Map<String, Object> voucher, List<Map<String, Object>> allocs, BigDecimal balance, boolean branded) {}

    private Slip slip(UUID paymentId) {
        Map<String, Object> v = jdbc.queryForList("""
            select p.*, coalesce(c.code, s.code) as party_code, coalesce(c.name, s.name) as party_name,
                   coalesce(c.name_bn, s.name_bn) as party_name_bn, coalesce(c.mobile, s.mobile) as party_mobile,
                   e.name as salesperson_name, e.name_bn as salesperson_name_bn, e.mobile as salesperson_mobile,
                   ch.cheque_no as cheque_no, ch.bank_name as cheque_bank, ch.branch_name as cheque_branch,
                   je.id as journal_id, je.entry_no, je.created_by,
                   (select a.name from journal_line jl join account a on a.id = jl.account_id
                     where jl.journal_id = je.id and a.party_type is null and a.code not in ('5500','4300')
                     limit 1) as money_ledger
            from payment p
            left join customer c on p.party_type = 'CUSTOMER' and c.id = p.party_id
            left join supplier s on p.party_type = 'SUPPLIER' and s.id = p.party_id
            left join employee e on p.party_type = 'CUSTOMER' and e.id = c.salesperson_id
            left join cheque ch on ch.payment_id = p.id
            left join journal_entry je on je.source_id = p.id and je.source_type in ('RECEIPT','PAYMENT')
            where p.id = ?
        """, paymentId).stream().findFirst().orElseThrow(() -> new ApiException("Voucher not found"));
        UUID journal = (UUID) v.get("journal_id");
        List<Map<String, Object>> allocs = journal == null ? List.of() : bills.allocationsOf(journal);
        // the salesperson who actually made this sale (same source the sales invoice PDF uses) takes
        // precedence over the customer's generically assigned rep, which only applies when this receipt
        // settles no specific sale (e.g. a pure advance with no bill picked)
        Map<String, Object> saleSp = journal == null ? null : bills.saleSalespersonOf(journal);
        if (saleSp != null && saleSp.get("full_name") != null) {
            v.put("salesperson_name", saleSp.get("full_name"));
            v.put("salesperson_name_bn", saleSp.get("full_name_bn"));
            v.put("salesperson_mobile", saleSp.get("mobile"));
        }
        Object balance = bills.openItems((String) v.get("party_type"), (UUID) v.get("party_id")).get("balance");
        boolean customerReceipt = "IN".equals(v.get("direction")) && "CUSTOMER".equals(v.get("party_type"));
        boolean supplierPayment = "OUT".equals(v.get("direction")) && "SUPPLIER".equals(v.get("party_type"));
        boolean branded = customerReceipt || supplierPayment;
        if (branded) {
            // the party's balance just before/after this voucher's own posting — same "balance as it
            // stood then" idea as the sales invoice's running-balance box — not today's live balance,
            // which could have moved since if other receipts/payments posted after this one
            Object pd = v.get("payment_date");
            LocalDate paymentDate = pd instanceof java.sql.Date d ? d.toLocalDate() : pd instanceof LocalDate l ? l : null;
            BigDecimal[] bal = customerReceipt
                ? ledgers.customerBalanceAround((UUID) v.get("party_id"), paymentId, paymentDate, List.of("RECEIPT", "PAYMENT"))
                : ledgers.supplierBalanceAround((UUID) v.get("party_id"), paymentId, paymentDate, List.of("RECEIPT", "PAYMENT"));
            v.put("balance_before", bal[0]);
            v.put("balance_after", bal[1]);
        }
        return new Slip(v, allocs, (BigDecimal) balance, branded);
    }

    /** Same as {@link #record}, but the money side lands on {@code cashAccount} (e.g. "1010" Bank). */
    @Transactional
    public Payment record(String direction, String partyType, UUID partyId,
                          BigDecimal amount, String method, String note, String cashAccount) {
        return record(direction, partyType, partyId, amount, method, note, cashAccount, null, null);
    }

    @Transactional
    public Payment record(String direction, String partyType, UUID partyId,
                          BigDecimal amount, String method, String note, String cashAccount,
                          String bankAccountNo, String bankBranch) {
        return post(direction, partyType, partyId, LocalDate.now(), amount, null, method, note, cashAccount,
            bankAccountNo, bankBranch, null, null, null);
    }

    private Payment post(String direction, String partyType, UUID partyId, LocalDate date,
                         BigDecimal amount, BigDecimal discount, String method, String note, String cashAccount,
                         String bankAccountNo, String bankBranch, String reference, BigDecimal aitIn, BigDecimal vdsIn) {
        if (!"IN".equals(direction) && !"OUT".equals(direction))
            throw new ApiException("Payment direction must be IN or OUT");
        if (amount == null || amount.signum() <= 0)
            throw new ApiException("Payment amount must be positive");
        BigDecimal disc = discount == null ? BigDecimal.ZERO : discount;
        if (disc.signum() < 0) throw new ApiException("Discount can't be negative");
        BigDecimal ait = aitIn == null ? BigDecimal.ZERO : aitIn, vds = vdsIn == null ? BigDecimal.ZERO : vdsIn;
        if (ait.signum() < 0 || vds.signum() < 0) throw new ApiException("Tax deducted at source can't be negative");
        if (partyId == null) throw new ApiException("Pick a " + ("IN".equals(direction) ? "customer" : "supplier"));
        accounting.assertPeriodOpen(date);

        boolean in = "IN".equals(direction);
        Payment p = new Payment();
        p.setPaymentNo(docNo.next("PAY"));
        p.setVoucherNo(docNo.nextGaplessHash(in ? "RV" : "PV"));
        p.setDirection(direction);
        p.setPartyType(in ? "CUSTOMER" : "SUPPLIER");
        p.setPartyId(partyId);
        p.setAmount(amount);
        p.setDiscount(disc);
        p.setAit(ait);
        p.setVds(vds);
        p.setMethod(method == null ? "CASH" : method);
        p.setNote(note);
        p.setReference(reference);
        p.setBankAccountNo(bankAccountNo);
        p.setBankBranch(bankBranch);
        p.setPaymentDate(date);
        Payment saved = payments.save(p);

        // the party's account is settled by the cash plus discount plus any tax deducted at source
        BigDecimal settled = amount.add(disc).add(ait).add(vds);
        List<Leg> legs = new java.util.ArrayList<>();
        String narration = (in ? "Receipt " : "Payment ") + saved.getVoucherNo()
            + (reference == null ? "" : " ref " + reference) + (note == null || note.isBlank() ? "" : " - " + note);
        if (in) {        // receive from customer, settle that customer's AR ledger
            legs.add(Leg.debit(cashAccount, amount));
            if (disc.signum() > 0) legs.add(Leg.debit(DISCOUNT_ALLOWED, disc));
            if (ait.signum() > 0) legs.add(Leg.debit(VatService.AIT_CREDIT, ait));   // customer withheld income tax: our advance tax
            if (vds.signum() > 0) legs.add(Leg.debit(VatService.VDS_CREDIT, vds));   // customer withheld VAT: credit against our VAT
            legs.add(Leg.credit(ledgers.customerLedger(partyId).getCode(), settled));
        } else {         // pay supplier, settle that supplier's AP ledger
            legs.add(Leg.debit(ledgers.supplierLedger(partyId).getCode(), settled));
            legs.add(Leg.credit(cashAccount, amount));
            if (disc.signum() > 0) legs.add(Leg.credit(DISCOUNT_RECEIVED, disc));
            if (ait.signum() > 0) legs.add(Leg.credit(VatService.AIT_PAYABLE, ait)); // we withheld income tax: owed to NBR
            if (vds.signum() > 0) legs.add(Leg.credit(VatService.VDS_PAYABLE, vds)); // we withheld VAT: owed to NBR
        }
        accounting.post(date, narration, in ? "RECEIPT" : "PAYMENT", saved.getId(), legs);
        return saved;
    }

    /** Pays one supplier bill in full from a given cash ledger (a shop's own cash). */
    @Transactional
    public Payment payBill(UUID supplierId, UUID supplierBillId, LocalDate date, BigDecimal amount, String note, String cashAccount) {
        Payment p = post("OUT", "SUPPLIER", supplierId, date, amount, null, "CASH", note, cashAccount, null, null, null, null, null);
        UUID journal = jdbc.queryForObject("select id from journal_entry where source_id = ? and source_type = 'PAYMENT'", UUID.class, p.getId());
        // an older advance may already have taken part of the bill: the rest of this payment then stays as the advance
        List<Map<String, Object>> open = jdbc.queryForList("""
            select i.id, i.amount - coalesce((select sum(ba.amount) from bill_allocation ba
                                              where ba.bill_id = i.id and ba.credit_id not in (select c.id from party_item c where c.journal_id = ?)), 0) as open
            from party_item i where i.source_id = ? and i.kind = 'BILL'
        """, journal, supplierBillId);
        List<BillService.Alloc> pick = open.stream()
            .map(o -> new BillService.Alloc((UUID) o.get("id"), ((BigDecimal) o.get("open")).min(amount)))
            .filter(x -> x.amount().signum() > 0).toList();
        if (!pick.isEmpty()) bills.allocate(journal, pick);
        return p;
    }
}
