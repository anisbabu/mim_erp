package com.mim.erp.accounting;

import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Old software's unpaid bills under the customers' opening balances. */
@RestController
@RequestMapping("/api/accounting/opening-bills")
public class OpeningBillController {

    private final OpeningBillService service;

    public OpeningBillController(OpeningBillService service) { this.service = service; }

    @GetMapping
    public List<Map<String, Object>> parties() { return service.parties(); }

    @GetMapping("/{customerId}")
    public Map<String, Object> party(@PathVariable UUID customerId) { return service.party(customerId); }

    @PostMapping("/{customerId}")
    public Map<String, Object> add(@PathVariable UUID customerId, @RequestBody OpeningBillService.Form form) { return Map.of("id", service.add(customerId, form)); }

    /** Many bills at once, from a file of the old software; all or nothing. */
    @PostMapping("/import")
    public Map<String, Object> load(@RequestBody List<OpeningBillService.ImportLine> lines) { return Map.of("loaded", service.load(lines)); }

    @PutMapping("/bill/{id}")
    public void change(@PathVariable UUID id, @RequestBody OpeningBillService.Form form) { service.change(id, form); }

    @DeleteMapping("/bill/{id}")
    public void remove(@PathVariable UUID id) { service.remove(id); }
}
