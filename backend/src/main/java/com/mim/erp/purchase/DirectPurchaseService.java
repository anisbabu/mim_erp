package com.mim.erp.purchase;

import com.mim.erp.accounting.ApprovalService;
import com.mim.erp.accounting.BillService;
import com.mim.erp.accounting.CashService;
import com.mim.erp.accounting.Payment;
import com.mim.erp.common.ApiException;
import com.mim.erp.common.DocNumberService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Direct purchase: goods in hand and the supplier paid on the spot, in one save. It runs the normal steps -
 * order (numbered DP-), full receipt, supplier bill, payment voucher - in one transaction, so stock and
 * accounts are the same as a purchase order done step by step, and either all of it is saved or none.
 */
@Service
public class DirectPurchaseService {

    /** date = purchase, receipt, bill and payment date (blank = today). method: CASH | BANK. */
    public record Request(UUID supplierId, UUID warehouseId, LocalDate date, String billNo, String note,
                          List<PurchaseDtos.CreatePoLine> lines, String method, String cashAccount,
                          String bankAccountNo, String bankBranch, String reference) {}

    private final PurchaseService purchase;
    private final CashService cash;
    private final ApprovalService approvals;
    private final BillService bills;
    private final DocNumberService docNo;
    private final JdbcTemplate jdbc;

    public DirectPurchaseService(PurchaseService purchase, CashService cash, ApprovalService approvals,
                                 BillService bills, DocNumberService docNo, JdbcTemplate jdbc) {
        this.purchase = purchase; this.cash = cash; this.approvals = approvals;
        this.bills = bills; this.docNo = docNo; this.jdbc = jdbc;
    }

    @Transactional
    public Map<String, Object> create(Request r) {
        if (r.supplierId() == null) throw new ApiException("Select a supplier");
        if (r.billNo() == null || r.billNo().isBlank()) throw new ApiException("Enter the supplier's bill number");
        if (!"CASH".equals(r.method()) && !"BANK".equals(r.method())) throw new ApiException("Pay by cash or bank");
        if (r.lines() == null || r.lines().isEmpty()) throw new ApiException("Add at least one product");
        for (var l : r.lines()) {
            if (l.productId() == null) throw new ApiException("Select a product on every line");
            if (l.qty() == null || l.qty().signum() <= 0) throw new ApiException("Enter a quantity on every line");
            if (!l.freeProduct() && (l.unitPrice() == null || l.unitPrice().signum() <= 0))
                throw new ApiException("Enter the unit price on every line, or tick Free");
        }
        if (r.lines().stream().allMatch(PurchaseDtos.CreatePoLine::freeProduct))
            throw new ApiException("Every line is free - there is nothing to pay. Use a purchase order instead");
        LocalDate date = r.date() == null ? LocalDate.now() : r.date();

        PurchaseOrder po = purchase.createPo(new PurchaseDtos.CreatePoRequest(
            r.supplierId(), r.note(), docNo.next("DP"), r.lines(), date));
        GoodsReceipt grn = purchase.receive(po.getId(), new PurchaseDtos.ReceiveRequest(r.warehouseId(),
            po.getLines().stream().map(l -> new PurchaseDtos.ReceiveLine(l.getId(), l.getQtyOrdered(), null, null)).toList(),
            r.billNo(), date, date, null, null, null, null, date, true));   // paid now, so due the same day

        Map<String, Object> bill = jdbc.queryForMap("""
            select b.id, b.bill_no, b.total from supplier_bill b join supplier_bill_line bl on bl.bill_id = b.id
            where bl.grn_id = ? and b.status = 'POSTED'
        """, grn.getId());
        BigDecimal total = (BigDecimal) bill.get("total");
        if (approvals.needsApproval(total))
            throw new ApiException("This payment is above the approval limit - use a purchase order and send the payment for approval");

        // this money is for this bill: not for the supplier's older bills, and an older advance stays as it was
        UUID billItem = bills.freeBill("SUPPLIER_BILL", (UUID) bill.get("id"));
        Payment p = cash.voucher(new CashService.VoucherRequest("OUT", "SUPPLIER", r.supplierId(), date, total, null,
            r.method(), r.cashAccount(), r.bankAccountNo(), r.bankBranch(),
            r.reference() == null || r.reference().isBlank() ? r.billNo().trim() : r.reference(),
            r.note(), List.of(new BillService.Alloc(billItem, total)), null, null));

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("poId", po.getId()); res.put("poNo", po.getPoNo());
        res.put("grnNo", grn.getGrnNo()); res.put("billNo", bill.get("bill_no"));
        res.put("paymentId", p.getId()); res.put("voucherNo", p.getVoucherNo());
        res.put("total", total);
        return res;
    }
}
