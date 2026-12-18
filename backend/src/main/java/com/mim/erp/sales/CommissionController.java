package com.mim.erp.sales;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Sales Person Commission report (screen + PDF) and the commission rate of each salesperson. */
@RestController
@RequestMapping("/api/sales/reports/commission")
public class CommissionController {

    private final CommissionService service;

    public CommissionController(CommissionService service) { this.service = service; }

    private static LocalDate day(String s) {
        return s == null || s.isBlank() ? LocalDate.now() : LocalDate.parse(s);
    }

    private static UUID id(String s) { return s == null || s.isBlank() ? null : UUID.fromString(s); }

    @GetMapping
    public Map<String, Object> report(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                                      @RequestParam(required = false) String salespersonId) {
        return service.report(day(from), day(to), id(salespersonId));
    }

    @GetMapping(value = "/pdf", produces = "application/pdf")
    public ResponseEntity<byte[]> pdf(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                                      @RequestParam(required = false) String salespersonId,
                                      @RequestParam(defaultValue = "en") String lang) {
        boolean bn = "bn".equalsIgnoreCase(lang);
        byte[] pdf = CommissionPdf.render(service.report(day(from), day(to), id(salespersonId)), bn);
        return ResponseEntity.ok().header("Content-Disposition",
            "inline; filename=\"sales-person-commission" + (bn ? "-bn" : "") + ".pdf\"").body(pdf);
    }

    @GetMapping("/rates")
    public List<Map<String, Object>> rates() { return service.rates(); }

    @PutMapping("/rates")
    public List<Map<String, Object>> saveRates(@RequestBody List<CommissionService.RateRequest> body) {
        return service.saveRates(body);
    }
}
