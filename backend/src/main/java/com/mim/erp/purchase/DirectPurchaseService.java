package com.mim.erp.purchase;

import com.mim.erp.common.ApiException;
import com.mim.erp.common.DocNumberService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Direct purchase: goods in hand without an earlier order, in one save. It runs the normal steps - order
 * (numbered PI#, like any purchase order), full receipt, supplier bill - in one transaction, so stock and accounts are the same as a
 * purchase order done step by step, and either all of it is saved or none. The bill stays in accounts
 * payable; it is paid later from Accounting - Payments.
 */
@Service
public class DirectPurchaseService {

    /** date = purchase, receipt and bill date (blank = today); the bill is due after the supplier's credit days. */
    public record Request(UUID supplierId, UUID warehouseId, LocalDate date, String billNo,
                          List<PurchaseDtos.CreatePoLine> lines) {}

    private final PurchaseService purchase;
    private final DocNumberService docNo;
    private final JdbcTemplate jdbc;

    public DirectPurchaseService(PurchaseService purchase, DocNumberService docNo, JdbcTemplate jdbc) {
        this.purchase = purchase; this.docNo = docNo; this.jdbc = jdbc;
    }

    @Transactional
    public Map<String, Object> create(Request r) {
        if (r.supplierId() == null) throw new ApiException("Select a supplier");
        if (r.billNo() == null || r.billNo().isBlank()) throw new ApiException("Enter the supplier's bill number");
        if (r.lines() == null || r.lines().isEmpty()) throw new ApiException("Add at least one product");
        for (var l : r.lines()) {
            if (l.productId() == null) throw new ApiException("Select a product on every line");
            if (l.qty() == null || l.qty().signum() <= 0) throw new ApiException("Enter a quantity on every line");
            if (!l.freeProduct() && (l.unitPrice() == null || l.unitPrice().signum() <= 0))
                throw new ApiException("Enter the unit price on every line, or tick Free");
        }
        if (r.lines().stream().allMatch(PurchaseDtos.CreatePoLine::freeProduct))
            throw new ApiException("Every line is free - there is nothing to bill. Use a purchase invoice instead");
        LocalDate date = r.date() == null ? LocalDate.now() : r.date();

        PurchaseOrder po = purchase.createPo(new PurchaseDtos.CreatePoRequest(
            r.supplierId(), null, docNo.nextHash("PI", "PI"), r.lines(), date));
        GoodsReceipt grn = purchase.receive(po.getId(), new PurchaseDtos.ReceiveRequest(r.warehouseId(),
            po.getLines().stream().map(l -> new PurchaseDtos.ReceiveLine(l.getId(), l.getQtyOrdered(), null, null)).toList(),
            r.billNo(), date, null, null, null, null, null, date, true));

        Map<String, Object> bill = jdbc.queryForMap("""
            select b.bill_no, b.total, b.due_date from supplier_bill b join supplier_bill_line bl on bl.bill_id = b.id
            where bl.grn_id = ? and b.status = 'POSTED'
        """, grn.getId());
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("poId", po.getId()); res.put("poNo", po.getPoNo());
        res.put("grnNo", grn.getGrnNo()); res.put("billNo", bill.get("bill_no"));
        res.put("total", bill.get("total")); res.put("dueDate", bill.get("due_date").toString());
        return res;
    }
}
