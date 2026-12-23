package com.mim.erp.sales;

import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Map;

/** Sales profit by product, customer, shop or salesperson (cost prices: managers, accounts and admin only). */
@RestController
@RequestMapping("/api/sales/reports/profit")
public class ProfitReportController {

    private final ProfitReportService service;

    public ProfitReportController(ProfitReportService service) { this.service = service; }

    @GetMapping
    public Map<String, Object> report(@RequestParam(required = false) String from, @RequestParam(required = false) String to,
                                      @RequestParam(defaultValue = "product") String by,
                                      @RequestParam(defaultValue = "all") String kind) {
        LocalDate t = to == null || to.isBlank() ? LocalDate.now() : LocalDate.parse(to);
        LocalDate f = from == null || from.isBlank() ? t.withDayOfMonth(1) : LocalDate.parse(from);
        return service.report(f, t, by, kind);
    }
}
