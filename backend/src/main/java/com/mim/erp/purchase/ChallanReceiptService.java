package com.mim.erp.purchase;

import com.mim.erp.common.ApiException;
import com.mim.erp.common.DocNumberService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/**
 * Receive by challan: goods arrive with the supplier's delivery challan before any invoice or prices. In one save
 * this makes the Purchase Invoice (PI#, marked "price not given", lines at the estimated price - normally the last
 * purchase price) and receives everything on it, so stock goes up at once. The supplier's invoice no. and the real
 * prices come later on "Supplier bill (prices)", which fixes the stock cost.
 */
@Service
public class ChallanReceiptService {

    /** estimate: the price to value the stock at until the bill (blank = last purchase price). */
    public record Line(UUID productId, BigDecimal qty, BigDecimal estimate, boolean freeProduct) {}
    public record Request(UUID supplierId, String challanNo, LocalDate date, UUID warehouseId, String note, List<Line> lines) {}

    private final PurchaseService purchase;
    private final DocNumberService docNo;
    private final JdbcTemplate jdbc;

    public ChallanReceiptService(PurchaseService purchase, DocNumberService docNo, JdbcTemplate jdbc) {
        this.purchase = purchase; this.docNo = docNo; this.jdbc = jdbc;
    }

    @Transactional
    public Map<String, Object> create(Request r) {
        if (r.supplierId() == null) throw new ApiException("Select a supplier");
        String challan = r.challanNo() == null ? "" : r.challanNo().trim();
        if (challan.isEmpty()) throw new ApiException("Enter the supplier's Challan No");
        if (r.warehouseId() == null) throw new ApiException("Select a warehouse to receive into");
        if (r.lines() == null || r.lines().isEmpty()) throw new ApiException("Add at least one product");
        Integer dup = jdbc.queryForObject("""
            select count(*) from goods_receipt g join purchase_order po on po.id = g.po_id
            where po.supplier_id = ? and lower(g.supplier_challan_no) = lower(?) and po.status <> 'CANCELLED'
        """, Integer.class, r.supplierId(), challan);
        if (dup != null && dup > 0) throw new ApiException("Challan No " + challan + " of this supplier is already received");

        Map<UUID, BigDecimal> last = purchase.lastPrices();
        List<PurchaseDtos.CreatePoLine> lines = new ArrayList<>();
        for (Line l : r.lines()) {
            if (l.productId() == null) throw new ApiException("Select a product on every line");
            if (l.qty() == null || l.qty().signum() <= 0) throw new ApiException("Enter a quantity on every line");
            BigDecimal est = l.freeProduct() ? BigDecimal.ZERO
                : l.estimate() != null && l.estimate().signum() > 0 ? l.estimate() : last.get(l.productId());
            if (!l.freeProduct() && (est == null || est.signum() <= 0))
                throw new ApiException("A product was never bought before - enter an estimated price for it");
            lines.add(new PurchaseDtos.CreatePoLine(l.productId(), l.qty(), est, l.freeProduct()));
        }
        LocalDate date = r.date() == null ? LocalDate.now() : r.date();

        PurchaseOrder po = purchase.createPo(new PurchaseDtos.CreatePoRequest(
            r.supplierId(), r.note(), docNo.nextHash("PI", "PI"), lines, date, true));
        GoodsReceipt grn = purchase.receive(po.getId(), new PurchaseDtos.ReceiveRequest(r.warehouseId(),
            po.getLines().stream().map(l -> new PurchaseDtos.ReceiveLine(l.getId(), l.getQtyOrdered(), null, null)).toList(),
            null, null, null, null, null, null, null, date, false, challan));

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("poId", po.getId()); res.put("poNo", po.getPoNo());
        res.put("grnNo", grn.getGrnNo()); res.put("challanNo", challan);
        res.put("value", grn.getGoodsValue());
        return res;
    }
}
