package com.mim.erp.accounting;

import com.mim.erp.accounting.AccountingService.Leg;
import com.mim.erp.auth.AppUser;
import com.mim.erp.auth.CurrentUserService;
import com.mim.erp.common.ApiException;
import com.mim.erp.common.DocNumberService;
import com.mim.erp.common.PdfKit;
import com.mim.erp.purchase.DirectPurchaseService;
import com.mim.erp.purchase.PurchaseDtos;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

/**
 * The cash of each shop. The office puts money in with a contra voucher (Dr Shop Cash / Cr Cash); the shop spends it on
 *   expenses:                      Dr expense ledger / Cr Shop Cash
 *   products from outside shops:   a direct purchase (stock and supplier bill), and when paid now Dr supplier / Cr Shop Cash
 * The shop can't spend more than it has. An accounts officer works with their own shops only.
 */
@Service
public class ShopCashService {

    public record ExpenseRequest(UUID shopId, LocalDate date, UUID expenseAccountId, BigDecimal amount, String note) {}
    public record BuyLine(UUID productId, BigDecimal qty, BigDecimal unitPrice) {}
    /** billNo blank = numbered here (outside shops often give no memo). */
    public record PurchaseRequest(UUID shopId, LocalDate date, UUID supplierId, UUID warehouseId, String billNo,
                                  List<BuyLine> lines, boolean paidNow) {}

    /** Ledgers a shop pays from its cash: not cost of goods, stock loss, depreciation, discounts or the owner's personal costs. */
    private static final String SHOP_EXPENSE = """
        a.type = 'EXPENSE' and a.active and a.party_type is null and a.name not ilike '(close%'
          and a.code not in ('5000', '5050', '5100', '5400', '5500', '5900')
          and coalesce(g.code, '') not in ('X-PUR', 'X-DSC', 'X-PER')
        """;

    private final JdbcTemplate jdbc;
    private final CurrentUserService currentUser;
    private final LedgerService ledgers;
    private final AccountingService accounting;
    private final OfficeReportService books;
    private final CashService cash;
    private final ApprovalService approvals;
    private final DirectPurchaseService purchases;
    private final DocNumberService docNo;

    public ShopCashService(JdbcTemplate jdbc, CurrentUserService currentUser, LedgerService ledgers, AccountingService accounting,
                           OfficeReportService books, CashService cash, ApprovalService approvals,
                           DirectPurchaseService purchases, DocNumberService docNo) {
        this.jdbc = jdbc; this.currentUser = currentUser; this.ledgers = ledgers; this.accounting = accounting;
        this.books = books; this.cash = cash; this.approvals = approvals; this.purchases = purchases; this.docNo = docNo;
    }

    // ------------------------------------------------------------------ reads
    /** The shops this user may see, each with its cash ledger and the money in it now. */
    @Transactional
    public List<Map<String, Object>> shops() {
        AppUser u = currentUser.me();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> s : jdbc.queryForList("select id, name, name_bn from shop order by code")) {
            UUID id = (UUID) s.get("id");
            if (!mayUse(u, id)) continue;
            String code = ledgers.shopCashLedger(id).getCode();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id); m.put("name", s.get("name")); m.put("nameBn", s.get("name_bn"));
            m.put("account", code); m.put("balance", balance(code));
            out.add(m);
        }
        return out;
    }

    /** What moved a shop's cash between two dates, with the balance after each entry, and what the shop bought. */
    @Transactional
    public Map<String, Object> book(UUID shopId, LocalDate from, LocalDate to) {
        checkShop(shopId);
        if (from == null || to == null || to.isBefore(from)) throw new ApiException("Check the dates");
        String code = ledgers.shopCashLedger(shopId).getCode();
        Map<String, Object> book = books.cashBook(code, from, to);
        Map<UUID, Map<String, Object>> expenses = new HashMap<>();
        jdbc.queryForList("select id, status from petty_cash_voucher where shop_id = ?", shopId).forEach(r -> expenses.put((UUID) r.get("id"), r));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) book.get("rows");
        for (Map<String, Object> r : rows) {
            Map<String, Object> e = expenses.get((UUID) r.get("sourceId"));
            r.put("expenseId", e == null ? null : e.get("id"));
            r.put("cancelled", e != null && "CANCELLED".equals(e.get("status")));
        }
        book.put("balance", balance(code));
        book.put("purchases", jdbc.queryForList("""
            select po.id, po.po_no as "poNo", po.order_date::text as date, s.name as supplier, s.name_bn as "supplierBn", b.total,
                   greatest(coalesce((select pi.amount - coalesce((select sum(ba.amount) from bill_allocation ba where ba.bill_id = pi.id), 0)
                                      from party_item pi where pi.source_id = b.id and pi.kind = 'BILL' limit 1), 0), 0) as due,
                   (select string_agg(trim_scale(l.qty_ordered) || ' x ' || coalesce(p.full_name, p.name), ', ' order by l.line_no)
                      from po_line l join product p on p.id = l.product_id where l.po_id = po.id) as goods
            from purchase_order po join supplier s on s.id = po.supplier_id
            join lateral (select sb.id, sb.total from supplier_bill sb join supplier_bill_line sl on sl.bill_id = sb.id
                          join goods_receipt g on g.id = sl.grn_id where g.po_id = po.id and sb.status = 'POSTED' limit 1) b on true
            where po.shop_id = ? and po.order_date between ?::date and ?::date
            order by po.order_date desc, po.created_at desc
        """, shopId, from.toString(), to.toString()));
        return book;
    }

    /** Expense ledgers to choose from, the ones shops use most first. */
    public List<Map<String, Object>> expenseLedgers() {
        return jdbc.queryForList("""
            select a.id, a.code, a.name, a.name_bn as "nameBn", g.name as "group"
            from account a left join account_group g on g.id = a.group_id
            where %s
            order by (select count(*) from petty_cash_voucher v where v.expense_account_id = a.id) desc, a.name
        """.formatted(SHOP_EXPENSE));
    }

    // ------------------------------------------------------------------ expense
    @Transactional
    public Map<String, Object> expense(ExpenseRequest r) {
        checkShop(r.shopId());
        if (r.expenseAccountId() == null) throw new ApiException("Select what the money was spent on");
        BigDecimal amount = money(r.amount());
        LocalDate date = day(r.date());
        String ledger = jdbc.queryForList("select a.code from account a left join account_group g on g.id = a.group_id where a.id = ? and "
            + SHOP_EXPENSE, String.class, r.expenseAccountId()).stream().findFirst()
            .orElseThrow(() -> new ApiException("This ledger is not a shop expense"));
        String shopCash = spend(r.shopId(), amount);

        UUID id = UUID.randomUUID();
        String no = docNo.nextHash("SE", "SE"), note = blank(r.note());
        if (note != null && note.length() > 255) throw new ApiException("The note is too long (max 255 characters)");
        jdbc.update("""
            insert into petty_cash_voucher (id, voucher_no, shop_id, amount, expense_account_id, description, voucher_date, created_by)
            values (?,?,?,?,?,?,?::date,?)
        """, id, no, r.shopId(), amount, r.expenseAccountId(), note, date.toString(), currentUser.principal().userId());
        accounting.post(date, "Shop expense " + no + (note == null ? "" : " - " + note), "PETTY_CASH", id,
            List.of(Leg.debit(ledger, amount), Leg.credit(shopCash, amount)));
        return result("id", id, "voucherNo", no, "amount", amount, "balance", balance(shopCash));
    }

    /** A wrong expense: its posting is reversed today and the money is back in the shop's cash. */
    @Transactional
    public Map<String, Object> cancelExpense(UUID id, String reason) {
        Map<String, Object> v = jdbc.queryForList("select shop_id, voucher_no, status from petty_cash_voucher where id = ? for update", id)
            .stream().findFirst().orElseThrow(() -> new ApiException("Expense not found"));
        checkShop((UUID) v.get("shop_id"));
        if ("CANCELLED".equals(v.get("status"))) throw new ApiException("This expense is already cancelled");
        String why = blank(reason);
        if (why == null) throw new ApiException("Write the reason");
        if (why.length() > 255) why = why.substring(0, 255);
        for (UUID je : ledgers.standingEntries("PETTY_CASH", id))
            accounting.reverse(je, "expense " + v.get("voucher_no") + " cancelled - " + why, LocalDate.now());
        jdbc.update("update petty_cash_voucher set status = 'CANCELLED', cancel_reason = ? where id = ?", why, id);
        return result("voucherNo", v.get("voucher_no"), "balance", balance(ledgers.shopCashLedger((UUID) v.get("shop_id")).getCode()));
    }

    // ------------------------------------------------------------------ products from an outside shop
    /** Stock, supplier bill and (paid now) the payment from the shop's cash, all saved or none. */
    @Transactional
    public Map<String, Object> purchase(PurchaseRequest r) {
        checkShop(r.shopId());
        if (r.supplierId() == null) throw new ApiException("Select the shop you bought from");
        if (r.warehouseId() == null) throw new ApiException("Select a warehouse to receive into");
        if (r.lines() == null || r.lines().isEmpty()) throw new ApiException("Add at least one product");
        LocalDate date = day(r.date());
        String billNo = blank(r.billNo()) == null ? docNo.nextHash("CM", "CM") : r.billNo().trim();
        if (billNo.length() > 30) throw new ApiException("The memo number is too long (max 30 characters)");

        Map<String, Object> bought = purchases.create(new DirectPurchaseService.Request(r.supplierId(), r.warehouseId(), date, billNo,
            r.lines().stream().map(l -> new PurchaseDtos.CreatePoLine(l.productId(), l.qty(), l.unitPrice(), false)).toList()));
        jdbc.update("update purchase_order set shop_id = ? where id = ?", r.shopId(), bought.get("poId"));
        BigDecimal total = (BigDecimal) bought.get("total");
        Map<String, Object> out = new LinkedHashMap<>(bought);
        out.put("paid", r.paidNow());
        if (r.paidNow()) {
            if (approvals.needsApproval(total))
                throw new ApiException("Payments above " + approvals.limit().stripTrailingZeros().toPlainString()
                    + " need approval - choose Pay later");
            String shopCash = spend(r.shopId(), total);
            UUID bill = jdbc.queryForObject("""
                select sb.id from supplier_bill sb join supplier_bill_line sl on sl.bill_id = sb.id join goods_receipt g on g.id = sl.grn_id
                where g.po_id = ? and sb.status = 'POSTED' limit 1
            """, UUID.class, bought.get("poId"));
            Payment p = cash.payBill(r.supplierId(), bill, date, total, PdfKit.docNo((String) bought.get("poNo")) + " paid from shop cash", shopCash);
            out.put("voucherNo", p.getVoucherNo());
        }
        out.put("balance", balance(ledgers.shopCashLedger(r.shopId()).getCode()));
        return out;
    }

    // ------------------------------------------------------------------ prints
    public byte[] expensePdf(UUID id, boolean bn) {
        Map<String, Object> v = jdbc.queryForList("""
            select v.*, s.name as shop, s.name_bn as shop_bn, a.name as expense, a.name_bn as expense_bn,
                   coalesce(nullif(trim(u.full_name), ''), u.username) as entered_by
            from petty_cash_voucher v join shop s on s.id = v.shop_id join account a on a.id = v.expense_account_id
            left join app_user u on u.id = v.created_by where v.id = ?
        """, id).stream().findFirst().orElseThrow(() -> new ApiException("Expense not found"));
        checkShop((UUID) v.get("shop_id"));
        return ShopCashPdf.expense(v, bn);
    }

    /** {@code id} is the purchase order of a purchase made for a shop; paid and due are as they stand now. */
    public byte[] purchasePdf(UUID id, boolean bn) {
        Map<String, Object> v = jdbc.queryForList("""
            select po.po_no, po.order_date, po.shop_id, sh.name as shop, sh.name_bn as shop_bn, s.name as supplier, s.name_bn as supplier_bn,
                   s.mobile as supplier_mobile, b.supplier_invoice_no as memo, b.total,
                   coalesce((select nullif(trim(u.full_name), '') from app_user u where u.username = b.created_by), b.created_by) as entered_by,
                   greatest(coalesce((select pi.amount - coalesce((select sum(ba.amount) from bill_allocation ba where ba.bill_id = pi.id), 0)
                                      from party_item pi where pi.source_id = b.id and pi.kind = 'BILL' limit 1), 0), 0) as due,
                   (select string_agg(distinct p.voucher_no, ', ') from party_item pi join bill_allocation ba on ba.bill_id = pi.id
                      join party_item c on c.id = ba.credit_id join payment p on p.id = c.source_id
                     where pi.source_id = b.id and pi.kind = 'BILL') as vouchers
            from purchase_order po join shop sh on sh.id = po.shop_id join supplier s on s.id = po.supplier_id
            join lateral (select sb.* from supplier_bill sb join supplier_bill_line sl on sl.bill_id = sb.id
                          join goods_receipt g on g.id = sl.grn_id where g.po_id = po.id and sb.status = 'POSTED' limit 1) b on true
            where po.id = ?
        """, id).stream().findFirst().orElseThrow(() -> new ApiException("Purchase not found"));
        checkShop((UUID) v.get("shop_id"));
        return ShopCashPdf.purchase(v, jdbc.queryForList("""
            select coalesce(p.full_name, p.name) as name, p.name_bn, p.unit, l.qty_ordered as qty, l.unit_price
            from po_line l join product p on p.id = l.product_id where l.po_id = ? order by l.line_no
        """, id), bn);
    }

    // ------------------------------------------------------------------ helpers
    private static boolean mayUse(AppUser u, UUID shopId) {
        return switch (u.getRole()) {
            case "ADMIN", "ACCOUNTANT" -> true;
            case "ACCOUNTS_OFFICER", "MANAGER" -> u.getShopIds().contains(shopId);
            default -> false;
        };
    }

    /** The cash book of another shop (or of all of them) is not for an accounts officer; the main cash book is open to them. */
    public void checkCashBook(String code) {
        if (!"ACCOUNTS_OFFICER".equals(currentUser.principal().role())) return;
        if (OfficeReportService.ALL_CASH.equals(code)) throw new ApiException("Select your own shop");
        jdbc.queryForList("select s.id from shop s join account a on a.id = s.cash_account_id where a.code = ?", UUID.class, code).forEach(this::checkShop);
    }

    private void checkShop(UUID shopId) {
        if (shopId == null) throw new ApiException("Select a shop");
        if (!mayUse(currentUser.me(), shopId)) throw new ApiException("That is not your shop");
    }

    /** The shop's cash ledger, once it is sure the money is there. The shop is locked, so two entries can't spend the same money. */
    private String spend(UUID shopId, BigDecimal amount) {
        jdbc.queryForList("select id from shop where id = ? for update", UUID.class, shopId);
        String code = ledgers.shopCashLedger(shopId).getCode();
        BigDecimal has = balance(code);
        if (has.compareTo(amount) < 0)
            throw new ApiException("Not enough shop cash: " + has.setScale(2, RoundingMode.HALF_UP).toPlainString()
                + " in hand. Ask the office to give money to the shop");
        return code;
    }

    private BigDecimal balance(String code) {
        LocalDate today = LocalDate.now();
        return (BigDecimal) books.cashBook(code, today, today).get("closing");
    }

    private static BigDecimal money(BigDecimal v) {
        if (v == null || v.signum() <= 0) throw new ApiException("Amount must be positive");
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static LocalDate day(LocalDate d) {
        if (d == null) return LocalDate.now();
        if (d.isAfter(LocalDate.now())) throw new ApiException("The date can't be in the future");
        return d;
    }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    private static Map<String, Object> result(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }
}
