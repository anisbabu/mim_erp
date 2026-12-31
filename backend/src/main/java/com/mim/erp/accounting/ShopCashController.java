package com.mim.erp.accounting;

import com.mim.erp.common.PdfKit;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Shop cash: expenses of a shop and products it buys from outside shops. Whose shop it is, is checked in the service. */
@RestController
@RequestMapping("/api/shop-cash")
public class ShopCashController {

    public record CancelRequest(String reason) {}

    private final ShopCashService service;

    public ShopCashController(ShopCashService service) { this.service = service; }

    @GetMapping("/shops")
    public List<Map<String, Object>> shops() { return service.shops(); }

    @GetMapping
    public Map<String, Object> book(@RequestParam UUID shopId, @RequestParam LocalDate from, @RequestParam LocalDate to) {
        return service.book(shopId, from, to);
    }

    @GetMapping("/expense-ledgers")
    public List<Map<String, Object>> expenseLedgers() { return service.expenseLedgers(); }

    @PostMapping("/expense")
    public Map<String, Object> expense(@RequestBody ShopCashService.ExpenseRequest r) { return service.expense(r); }

    @PostMapping("/expense/{id}/cancel")
    public Map<String, Object> cancel(@PathVariable UUID id, @RequestBody CancelRequest r) { return service.cancelExpense(id, r.reason()); }

    @PostMapping("/purchase")
    public Map<String, Object> purchase(@RequestBody ShopCashService.PurchaseRequest r) { return service.purchase(r); }

    @GetMapping(value = "/expense/{id}/pdf", produces = "application/pdf")
    public ResponseEntity<byte[]> expensePdf(@PathVariable UUID id, @RequestParam(defaultValue = "en") String lang) {
        return pdf(service.expensePdf(id, PdfKit.isBn(lang)), "shop-expense");
    }

    @GetMapping(value = "/purchase/{id}/pdf", produces = "application/pdf")
    public ResponseEntity<byte[]> purchasePdf(@PathVariable UUID id, @RequestParam(defaultValue = "en") String lang) {
        return pdf(service.purchasePdf(id, PdfKit.isBn(lang)), "shop-purchase");
    }

    private static ResponseEntity<byte[]> pdf(byte[] body, String name) {
        return ResponseEntity.ok().header("Content-Disposition", "inline; filename=\"" + name + ".pdf\"").body(body);
    }
}
