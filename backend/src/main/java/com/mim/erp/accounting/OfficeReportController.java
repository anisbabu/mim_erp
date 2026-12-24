package com.mim.erp.accounting;

import com.mim.erp.common.PdfKit;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Map;

/** Cash Book (Detail) and Debtor Wise Profitability Statement, on screen and as PDF. Cost prices: accountant, manager, admin only. */
@RestController
@RequestMapping("/api/accounting/reports")
public class OfficeReportController {

    private final OfficeReportService service;

    public OfficeReportController(OfficeReportService service) { this.service = service; }

    private static LocalDate date(String s, LocalDate fallback) { return s == null || s.isBlank() ? fallback : LocalDate.parse(s); }

    /** account = 1000 (Cash) or 1300 (Petty Cash). */
    @GetMapping("/cash-book")
    public Map<String, Object> cashBook(@RequestParam(defaultValue = "1000") String account, @RequestParam(required = false) String from,
                                        @RequestParam(required = false) String to) {
        LocalDate f = date(from, LocalDate.now());
        return service.cashBook(account, f, date(to, f));
    }

    @GetMapping(value = "/cash-book/pdf", produces = "application/pdf")
    public ResponseEntity<byte[]> cashBookPdf(@RequestParam(defaultValue = "1000") String account, @RequestParam(required = false) String from,
                                              @RequestParam(required = false) String to, @RequestParam(defaultValue = "en") String lang) {
        return pdf(OfficeReportPdf.cashBook(cashBook(account, from, to), PdfKit.isBn(lang)), "cash-book");
    }

    /** order = name (A-Z, as the old software prints it) or group (each customer group together). */
    @GetMapping("/debtor-profit")
    public Map<String, Object> debtorProfit(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                                            @RequestParam(defaultValue = "name") String order) {
        LocalDate t = date(to, LocalDate.now());
        return service.debtorProfit(date(from, t.withDayOfMonth(1)), t, order);
    }

    @GetMapping(value = "/debtor-profit/pdf", produces = "application/pdf")
    public ResponseEntity<byte[]> debtorProfitPdf(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                                                  @RequestParam(defaultValue = "name") String order, @RequestParam(defaultValue = "en") String lang) {
        return pdf(OfficeReportPdf.debtorProfit(debtorProfit(from, to, order), PdfKit.isBn(lang)), "debtor-profitability");
    }

    private static ResponseEntity<byte[]> pdf(byte[] body, String name) {
        return ResponseEntity.ok().header("Content-Disposition", "inline; filename=\"" + name + ".pdf\"").body(body);
    }
}
