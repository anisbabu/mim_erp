package com.mim.erp.purchase;

import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/purchase")
public class PurchaseController {

    private final PurchaseService service;
    private final PurchaseReturnService returns;
    private final DirectPurchaseService direct;
    private final ChallanReceiptService challans;

    public PurchaseController(PurchaseService service, PurchaseReturnService returns, DirectPurchaseService direct,
                              ChallanReceiptService challans) {
        this.service = service; this.returns = returns; this.direct = direct; this.challans = challans;
    }

    /** Goods receipts with their supplier bill details (optionally one supplier). */
    @GetMapping("/receipts")
    public List<java.util.Map<String, Object>> grnList(@RequestParam(required = false) UUID supplierId) {
        return returns.receipts(supplierId);
    }

    /** Key or correct the supplier's bill no., bill date and due date on a receipt. */
    @PutMapping("/receipts/{grnId}/bill")
    public java.util.Map<String, Object> updateBill(@PathVariable UUID grnId, @RequestBody PurchaseDtos.BillDetails b) {
        GoodsReceipt g = service.updateBill(grnId, b);
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("id", g.getId()); m.put("billNo", g.getBillNo()); m.put("billDate", g.getBillDate()); m.put("dueDate", g.getDueDate());
        return m;
    }

    @GetMapping("/returns")
    public List<java.util.Map<String, Object>> purchaseReturns() { return returns.list(); }

    @GetMapping("/returns/returnable/{grnId}")
    public java.util.Map<String, Object> returnable(@PathVariable UUID grnId) { return returns.returnable(grnId); }

    /** Printable debit note / purchase return slip; {@code lang=bn} prints Bangla. */
    @GetMapping(value = "/returns/{id}/pdf", produces = "application/pdf")
    public org.springframework.http.ResponseEntity<byte[]> returnPdf(@PathVariable UUID id, @RequestParam(defaultValue = "en") String lang) {
        boolean bn = "bn".equalsIgnoreCase(lang);
        return org.springframework.http.ResponseEntity.ok()
            .header("Content-Disposition", "inline; filename=\"debit-note-" + id + (bn ? "-bn" : "") + ".pdf\"")
            .body(returns.pdf(id, bn));
    }

    @PostMapping("/returns")
    public java.util.Map<String, Object> createReturn(@RequestBody PurchaseReturnService.CreateRequest req) {
        return returns.create(req);
    }

    /** Goods in hand: order, receipt and supplier bill in one save; the bill is paid later. */
    /** Goods in on the supplier's challan, before the invoice: makes the PI (price not given) and receives it. */
    @PostMapping("/challan-receipts")
    public java.util.Map<String, Object> challanReceipt(@RequestBody ChallanReceiptService.Request req) {
        return challans.create(req);
    }

    @PostMapping("/direct")
    public java.util.Map<String, Object> directPurchase(@RequestBody DirectPurchaseService.Request req) {
        return direct.create(req);
    }

    @PostMapping("/orders")
    public PurchaseOrder createPo(@RequestBody PurchaseDtos.CreatePoRequest req) {
        return service.createPo(req);
    }

    @GetMapping("/orders/open")
    public List<PurchaseOrder> openOrders() { return service.openOrders(); }

    @GetMapping("/orders")
    public List<PurchaseOrder> allOrders() { return service.allOrders(); }

    /** Every product's unit price on its most recent PO line, for the new-PO form to default to. */
    @GetMapping("/orders/last-prices")
    public java.util.Map<UUID, java.math.BigDecimal> lastPrices() { return service.lastPrices(); }

    /** Receipt, bill and payment status of every PO (merged into the PO list). */
    @GetMapping("/orders/progress")
    public java.util.Collection<java.util.Map<String, Object>> progress() { return service.progress(); }

    /** Supplier-wise PO report: ordered, received and balance quantity per PO line. */
    @GetMapping("/reports/supplier-po")
    public List<java.util.Map<String, Object>> supplierPoReport(@RequestParam(required = false) UUID supplierId,
            @RequestParam(required = false) java.time.LocalDate from, @RequestParam(required = false) java.time.LocalDate to) {
        return service.supplierPoReport(supplierId, from, to);
    }

    /** Full details for the PO details page. */
    @GetMapping("/orders/{poId}")
    public PurchaseDtos.PoDetails details(@PathVariable UUID poId) {
        return service.viewDetails(poId);
    }

    /** Edit an open purchase order (what has been received stays as it is). */
    @PutMapping("/orders/{poId}")
    public java.util.Map<String, Object> editPo(@PathVariable UUID poId, @RequestBody PurchaseDtos.EditPoRequest req) {
        PurchaseOrder po = service.editPo(poId, req);
        return java.util.Map.of("id", po.getId(), "poNo", po.getPoNo(), "revision", po.getRevision());
    }

    /** Cancel an order nothing has been received on. */
    @PostMapping("/orders/{poId}/cancel")
    public java.util.Map<String, Object> cancelPo(@PathVariable UUID poId, @RequestBody PurchaseDtos.ReasonRequest req) {
        PurchaseOrder po = service.cancelPo(poId, req.reason());
        return java.util.Map.of("id", po.getId(), "poNo", po.getPoNo(), "status", po.getStatus());
    }

    /** Close what is still to come on a partly received order. */
    @PostMapping("/orders/{poId}/close")
    public java.util.Map<String, Object> closePo(@PathVariable UUID poId, @RequestBody PurchaseDtos.ReasonRequest req) {
        PurchaseOrder po = service.closeRest(poId, req.reason());
        return java.util.Map.of("id", po.getId(), "poNo", po.getPoNo(), "status", po.getStatus());
    }

    /** Side-by-side view for the receive screen. */
    @GetMapping("/orders/{poId}/receive-view")
    public PurchaseDtos.PoView receiveView(@PathVariable UUID poId) {
        return service.view(poId);
    }

    @GetMapping("/orders/{poId}/receipts")
    public java.util.List<PurchaseDtos.ReceiptView> receipts(@PathVariable UUID poId) {
        return service.receiptHistory(poId);
    }

    /** Receive goods against the PO into one warehouse. */
    @PostMapping("/orders/{poId}/receive")
    public GoodsReceipt receive(@PathVariable UUID poId,
                                @RequestBody PurchaseDtos.ReceiveRequest req) {
        // goods from a supplier always come with its delivery challan: the screen must give its number
        if (req.supplierChallanNo() == null || req.supplierChallanNo().isBlank())
            throw new com.mim.erp.common.ApiException("Enter the supplier's Challan No");
        return service.receive(poId, req);
    }
}
