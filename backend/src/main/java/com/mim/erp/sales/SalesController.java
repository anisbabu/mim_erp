package com.mim.erp.sales;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import com.mim.erp.common.PdfKit;
import java.util.UUID;

@RestController
@RequestMapping("/api/sales")
public class SalesController {

    private final SalesService service;
    private final SoStatusService soStatus;
    private final WhatsAppShareService whatsappShare;

    public SalesController(SalesService service, SoStatusService soStatus, WhatsAppShareService whatsappShare) {
        this.service = service;
        this.soStatus = soStatus;
        this.whatsappShare = whatsappShare;
    }

    /** Workflow 1 (SO_FIRST): create order, system splits into per-warehouse challans. */
    @PostMapping("/orders")
    public SalesDtos.OrderResult createOrder(@RequestBody SalesDtos.CreateOrderRequest req) {
        return service.createOrder(req);
    }

    /** Workflow 2 (DC_FIRST): issue a single-warehouse challan now. */
    @PostMapping("/challans")
    public DeliveryChallan issueChallan(@RequestBody SalesDtos.IssueChallanRequest req) {
        return service.issueChallan(req);
    }

    /** Workflow 2: day-end consolidation of a customer's challans into one invoice. */
    @PostMapping("/consolidate")
    public SalesDtos.OrderResult consolidate(@RequestBody SalesDtos.ConsolidateRequest req) {
        return service.consolidate(req);
    }

    /** Customers who have bought with cash or bank before (the Cash/Bank sale's customer list). */
    @GetMapping("/cash-customers")
    public java.util.List<UUID> cashCustomers() { return soStatus.cashCustomerIds(); }

    @GetMapping("/orders")
    public java.util.List<SalesOrder> orders() { return service.allOrders(); }

    /** Delivery and payment status of every order (merged into the orders list). */
    @GetMapping("/orders/progress")
    public java.util.Collection<java.util.Map<String, Object>> progress() { return soStatus.progress(null).values(); }

    /** Line items of one order — the orders list has no other way to see them (SalesOrder.lines is @JsonIgnore). */
    @GetMapping("/orders/{soId}/lines")
    public java.util.List<SalesDtos.SoLineView> orderLines(@PathVariable UUID soId) {
        return service.orderLines(soId);
    }

    /** Fulfil part or all of an order's backordered lines now that stock exists. */
    @PostMapping("/orders/{soId}/fulfill")
    public SalesOrder fulfill(@PathVariable UUID soId, @RequestBody SalesDtos.FulfillRequest req) {
        return service.fulfillOrder(soId, req);
    }

    /** The order with each line's delivered and still-to-deliver quantity, for the edit screen. */
    @GetMapping("/orders/{soId}/edit-view")
    public java.util.Map<String, Object> editView(@PathVariable UUID soId) { return service.editView(soId); }

    /** Edit what has not been delivered yet (Manager / Admin, with a reason). */
    @PutMapping("/orders/{soId}")
    public java.util.Map<String, Object> editOrder(@PathVariable UUID soId, @RequestBody SalesDtos.EditOrderRequest req) {
        SalesOrder so = service.editOrder(soId, req);
        return java.util.Map.of("id", so.getId(), "soNo", so.getSoNo(), "status", so.getStatus(), "revision", so.getRevision());
    }

    /** Cancel a sale nothing has been delivered on. */
    @PostMapping("/orders/{soId}/cancel")
    public java.util.Map<String, Object> cancelOrder(@PathVariable UUID soId, @RequestBody SalesDtos.ReasonRequest req) {
        SalesOrder so = service.cancelOrder(soId, req.reason());
        return java.util.Map.of("id", so.getId(), "soNo", so.getSoNo(), "status", so.getStatus());
    }

    /** What has not been delivered on a partly delivered sale will never go. */
    @PostMapping("/orders/{soId}/close")
    public java.util.Map<String, Object> closeOrder(@PathVariable UUID soId, @RequestBody SalesDtos.ReasonRequest req) {
        SalesOrder so = service.closeRest(soId, req.reason());
        return java.util.Map.of("id", so.getId(), "soNo", so.getSoNo(), "status", so.getStatus());
    }

    /** Every pickup (delivery challan) issued under an order — for the pickup-history view. */
    @GetMapping("/orders/{soId}/pickups")
    public java.util.List<SalesDtos.PickupView> orderPickups(@PathVariable UUID soId) {
        return service.orderPickups(soId);
    }

    /** Open (un-consolidated) challans — for the DC_FIRST day-end screen. */
    @GetMapping("/challans/open")
    public java.util.List<DeliveryChallan> openChallans() { return service.openChallans(); }

    /** All lines from open challans for one customer — for the consolidation review form. */
    @GetMapping("/challans/open/lines")
    public java.util.List<SalesDtos.ChallanLineView> openChallanLines(@RequestParam UUID customerId) {
        return service.openChallanLines(customerId);
    }

    /** All challans — for the list/search page. */
    @GetMapping("/challans")
    public java.util.List<DeliveryChallan> allChallans() { return service.allChallans(); }

    /** Download a sales invoice as PDF. */
    @GetMapping(value = "/orders/{soId}/invoice", produces = "application/pdf")
    public ResponseEntity<byte[]> invoice(@PathVariable UUID soId, @RequestParam(defaultValue = "en") String lang) {
        byte[] pdf = PdfKit.onLetter(service.generateInvoicePdf(soId, PdfKit.isBn(lang)));
        String filename = service.invoiceFileName(soId);
        return ResponseEntity.ok()
            .header("Content-Disposition", "attachment; filename=\"" + filename + "\"")
            .body(pdf);
    }

    /** Warehouse dispatch token — one page per warehouse DC. */
    @GetMapping(value = "/orders/{soId}/warehouse-token", produces = "application/pdf")
    public ResponseEntity<byte[]> warehouseToken(@PathVariable UUID soId, @RequestParam(defaultValue = "en") String lang,
                                                 @RequestParam(required = false) java.util.List<UUID> dc) {
        byte[] pdf = PdfKit.onLetter(service.generateWarehouseTokenPdf(soId, PdfKit.isBn(lang), dc));
        return ResponseEntity.ok()
            .header("Content-Disposition", "attachment; filename=\"" + service.orderTokenFileName(soId, dc) + "\"")
            .body(pdf);
    }

    /** Delivery challan PDF for all challans under a sales order. */
    @GetMapping(value = "/orders/{soId}/challan", produces = "application/pdf")
    public ResponseEntity<byte[]> orderChallan(@PathVariable UUID soId, @RequestParam(defaultValue = "en") String lang,
                                               @RequestParam(required = false) java.util.List<UUID> dc) {
        byte[] pdf = PdfKit.onLetter(service.generateOrderChallanPdf(soId, PdfKit.isBn(lang), dc));
        return ResponseEntity.ok()
            .header("Content-Disposition", "attachment; filename=\"" + service.orderChallanFileName(soId, dc) + "\"")
            .body(pdf);
    }

    /** Dispatch token for one pickup (one challan) of an order collected in parts. */
    @GetMapping(value = "/challans/{dcId}/token", produces = "application/pdf")
    public ResponseEntity<byte[]> challanToken(@PathVariable UUID dcId, @RequestParam(defaultValue = "en") String lang) {
        byte[] pdf = PdfKit.onLetter(service.generateChallanTokenPdf(dcId, PdfKit.isBn(lang)));
        return ResponseEntity.ok()
            .header("Content-Disposition", "attachment; filename=\"" + service.tokenFileName(dcId) + "\"")
            .body(pdf);
    }

    /** Download a delivery challan as PDF. */
    @GetMapping(value = "/challans/{dcId}/pdf", produces = "application/pdf")
    public ResponseEntity<byte[]> challanPdf(@PathVariable UUID dcId, @RequestParam(defaultValue = "en") String lang) {
        byte[] pdf = PdfKit.onLetter(service.generateChallanPdf(dcId, PdfKit.isBn(lang)));
        String filename = service.challanFileName(dcId);
        return ResponseEntity.ok()
            .header("Content-Disposition", "attachment; filename=\"" + filename + "\"")
            .body(pdf);
    }

    public record WhatsAppSendResult(String sentTo, String waUrl, String pdfPath, String fileName, String text) {
        static WhatsAppSendResult of(WhatsAppShareService.ShareResult r) {
            return new WhatsAppSendResult(r.sentTo(), r.waUrl(), r.pdfPath(), r.fileName(), r.text());
        }
    }

    /** auto = the Meta Cloud API is set up and sends by itself; otherwise Share opens WhatsApp with the message typed in. */
    @GetMapping("/whatsapp/status")
    public java.util.Map<String, Object> whatsappStatus() { return java.util.Map.of("auto", whatsappShare.auto()); }

    /** Share button — sends the dispatch token straight to the customer's WhatsApp (no OS share sheet). */
    @PostMapping("/orders/{soId}/whatsapp/token")
    public WhatsAppSendResult shareToken(@PathVariable UUID soId, @RequestParam(defaultValue = "en") String lang,
                                         @RequestParam(required = false) java.util.List<UUID> dc,
                                         @RequestParam(required = false) String to) {
        return WhatsAppSendResult.of(whatsappShare.shareOrderDoc(soId, WhatsAppShareService.DocKind.TOKEN, dc, lang, to));
    }

    @PostMapping("/orders/{soId}/whatsapp/challan")
    public WhatsAppSendResult shareOrderChallanWhatsApp(@PathVariable UUID soId, @RequestParam(defaultValue = "en") String lang,
                                                        @RequestParam(required = false) java.util.List<UUID> dc,
                                                        @RequestParam(required = false) String to) {
        return WhatsAppSendResult.of(whatsappShare.shareOrderDoc(soId, WhatsAppShareService.DocKind.CHALLAN, dc, lang, to));
    }

    @PostMapping("/orders/{soId}/whatsapp/invoice")
    public WhatsAppSendResult shareInvoiceWhatsApp(@PathVariable UUID soId, @RequestParam(defaultValue = "en") String lang,
                                                   @RequestParam(required = false) String to) {
        return WhatsAppSendResult.of(whatsappShare.shareOrderDoc(soId, WhatsAppShareService.DocKind.INVOICE, null, lang, to));
    }

    @PostMapping("/challans/{dcId}/whatsapp")
    public WhatsAppSendResult shareChallanWhatsApp(@PathVariable UUID dcId, @RequestParam(defaultValue = "en") String lang,
                                                   @RequestParam(required = false) String to) {
        return WhatsAppSendResult.of(whatsappShare.shareChallanDoc(dcId, lang, to));
    }
}
