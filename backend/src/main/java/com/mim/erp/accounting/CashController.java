package com.mim.erp.accounting;

import com.mim.erp.auth.CurrentUserService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/accounting")
public class CashController {

    private final CashService cash;
    private final ApprovalService approvals;
    private final ReceiptNoticeService notices;
    private final CurrentUserService currentUser;
    private final ShopCashService shops;

    public CashController(CashService cash, ApprovalService approvals, ReceiptNoticeService notices, CurrentUserService currentUser,
                          ShopCashService shops) {
        this.shops = shops; this.cash = cash; this.approvals = approvals; this.notices = notices; this.currentUser = currentUser;
    }

    /** Receipt (IN) / payment (OUT) voucher. Payment: {@code allocations} empty = settle the oldest bills first.
     *  Customer receipt: bills must be picked, or {@code onAccount} = advance, no bill. */
    public record PaymentRequest(String direction, String partyType, UUID partyId, LocalDate date,
                                 BigDecimal amount, BigDecimal discount, String method, String cashAccount,
                                 String note, String reference, String bankAccountNo, String bankBranch,
                                 List<BillService.Alloc> allocations, BigDecimal ait, BigDecimal vds,
                                 UUID shopId,   // receipt: the shop that took the money
                                 boolean onAccount) {}

    @GetMapping("/payments")
    public List<Map<String, Object>> payments(@RequestParam String direction,
                                              @RequestParam(defaultValue = "200") int limit) {
        currentUser.officerOnlyReceipts("IN".equals(direction));
        return cash.list(direction, limit);
    }

    @PostMapping("/payments")
    /** Posts the voucher, or (payment above the approval limit) queues it and returns {pending, requestNo}. */
    public Object payment(@RequestBody PaymentRequest r) {
        currentUser.officerOnlyReceipts("IN".equals(r.direction()) && "CUSTOMER".equals(r.partyType()));
        var req = new CashService.VoucherRequest(r.direction(), r.partyType(), r.partyId(), r.date(),
            r.amount(), r.discount(), r.method(), r.cashAccount(), r.bankAccountNo(), r.bankBranch(),
            r.reference(), r.note(), r.allocations(), r.ait(), r.vds());
        if ("OUT".equals(r.direction()) && approvals.needsApproval(r.amount())) return approvals.submitPayment(req);
        if (!"IN".equals(r.direction()) || !"CUSTOMER".equals(r.partyType())) return cash.voucher(req);
        if (r.shopId() != null) shops.checkShop(r.shopId());
        return cash.receipt(req, r.shopId(), r.onAccount());
    }

    /** Printable receipt / payment voucher (5.5 x 8.5 in slip); {@code lang=bn} prints Bangla,
     *  {@code anis=true} prints the blue "Anis style" branded slip instead of the classic green one. */
    @GetMapping(value = "/payments/{id}/pdf", produces = "application/pdf")
    public ResponseEntity<byte[]> voucherPdf(@PathVariable UUID id, @RequestParam(defaultValue = "en") String lang,
                                              @RequestParam(defaultValue = "false") boolean anis) {
        currentUser.officerOnlyReceipts(cash.isCustomerReceipt(id));
        boolean bn = "bn".equalsIgnoreCase(lang);
        return ResponseEntity.ok()
            .header("Content-Disposition", "inline; filename=\"voucher-" + id + (bn ? "-bn" : "") + ".pdf\"")
            .body(cash.voucherPdf(id, bn, anis));
    }

    /** The receipt as a PNG picture, to go with its WhatsApp message. */
    @GetMapping(value = "/payments/{id}/image", produces = "image/png")
    public ResponseEntity<byte[]> voucherImage(@PathVariable UUID id, @RequestParam(defaultValue = "en") String lang) {
        currentUser.officerOnlyReceipts(cash.isCustomerReceipt(id));
        return ResponseEntity.ok(cash.voucherImage(id, "bn".equalsIgnoreCase(lang)));
    }

    /** WhatsApp notice of a saved customer receipt: customer and salesperson. */
    @PostMapping("/payments/{id}/whatsapp")
    public List<ReceiptNoticeService.Notice> whatsapp(@PathVariable UUID id, @RequestParam(defaultValue = "en") String lang) {
        return notices.send(id, "bn".equalsIgnoreCase(lang));
    }

}
