package com.mim.erp.accounting;

import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Bank accounts. Reading is open to every login (each module's bank picker); changes are Accountant / Admin. */
@RestController
@RequestMapping("/api/accounting/banks")
public class BankAccountController {
    private final BankAccountService service;
    public BankAccountController(BankAccountService service) { this.service = service; }

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(defaultValue = "false") boolean activeOnly) { return service.list(activeOnly); }

    @PostMapping
    public Map<String, Object> create(@RequestBody BankAccountService.SaveRequest r) { return service.save(null, r); }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable UUID id, @RequestBody BankAccountService.SaveRequest r) { return service.save(id, r); }
}
