package com.mim.erp.accounting;

import com.mim.erp.common.PdfKit;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Bill wise details, Cash Book (Detail) and Debtor Wise Profitability Statement, on screen and as PDF. Cost prices: accountant, manager, admin only. */
@RestController
@RequestMapping("/api/accounting/reports")
public class OfficeReportController {

    private final OfficeReportService service;
    private final BillWiseReportService billWise;
    private final CreditCustomerService creditCustomers;
    private final ShopCashService shopCash;
    private final SupplierSalesService supplierSales;

    public OfficeReportController(OfficeReportService service, BillWiseReportService billWise, CreditCustomerService creditCustomers,
                                  ShopCashService shopCash, SupplierSalesService supplierSales) {
        this.supplierSales = supplierSales; this.shopCash = shopCash; this.service = service; this.billWise = billWise; this.creditCustomers = creditCustomers;
    }

    private static LocalDate date(String s, LocalDate fallback) { return s == null || s.isBlank() ? fallback : LocalDate.parse(s); }

    /** account = ALL (main Cash and every shop), 1000 (Cash), 1300 (Petty Cash) or the cash ledger of a shop, with its sales (an accounts officer: their own shops only). */
    @GetMapping("/cash-book")
    public Map<String, Object> cashBook(@RequestParam(defaultValue = "1000") String account, @RequestParam(required = false) String from,
                                        @RequestParam(required = false) String to) {
        shopCash.checkCashBook(account);
        LocalDate f = date(from, LocalDate.now());
        LocalDate t = date(to, f);
        return OfficeReportService.ALL_CASH.equals(account) ? service.allCashBook(f, t)
            : account.startsWith("1") ? service.cashBook(account, f, t) : service.shopCashBook(account, f, t);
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

    /** Open bills on a date with the payments against each; partyId / groupId narrow it to one party or group. */
    @GetMapping("/bill-wise")
    public Map<String, Object> billWise(@RequestParam(defaultValue = "SUPPLIER") String type, @RequestParam(required = false) String asOf,
                                        @RequestParam(required = false) UUID partyId, @RequestParam(required = false) UUID groupId) {
        return billWise.billWise(type, date(asOf, LocalDate.now()), partyId, groupId);
    }

    @GetMapping(value = "/bill-wise/pdf", produces = "application/pdf")
    public ResponseEntity<byte[]> billWisePdf(@RequestParam(defaultValue = "SUPPLIER") String type, @RequestParam(required = false) String asOf,
                                              @RequestParam(required = false) UUID partyId, @RequestParam(required = false) UUID groupId,
                                              @RequestParam(defaultValue = "en") String lang) {
        return pdf(StatementPdf.billWise(billWise(type, asOf, partyId, groupId), PdfKit.isBn(lang)), "bill-wise-details");
    }

    /** Every credit customer with the balance on a date. */
    @GetMapping("/credit-customers")
    public List<Map<String, Object>> creditCustomers(@RequestParam(required = false) String asOf) {
        return creditCustomers.list(date(asOf, LocalDate.now()));
    }

    /** New Year letters (dues cleared, or amount due), one page per chosen customer; refused if untrue for one of them. */
    @PostMapping(value = "/credit-customers/letters", produces = "application/pdf")
    public ResponseEntity<byte[]> letters(@RequestBody CreditCustomerService.LetterRequest r) {
        return pdf(creditCustomers.letters(r), "customer-letters");
    }

    /** What each customer bought, by supplier. credit = the credit customers only. */
    @GetMapping("/supplier-sales")
    public List<Map<String, Object>> supplierSales(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                                                   @RequestParam(defaultValue = "true") boolean credit) {
        LocalDate t = date(to, LocalDate.now());
        return supplierSales.list(date(from, t.withDayOfYear(1)), t, credit);
    }

    /** The chosen customers as one PDF, or as a zip with a PDF for each. */
    @PostMapping("/supplier-sales/print")
    public ResponseEntity<byte[]> supplierSalesPrint(@RequestBody SupplierSalesService.PdfRequest r, @RequestParam(defaultValue = "en") String lang) {
        return ResponseEntity.ok().header("Content-Type", r.separate() ? "application/zip" : "application/pdf")
            .body(supplierSales.print(r, PdfKit.isBn(lang)));
    }

    private static ResponseEntity<byte[]> pdf(byte[] body, String name) {
        return ResponseEntity.ok().header("Content-Disposition", "inline; filename=\"" + name + ".pdf\"").body(body);
    }
}
