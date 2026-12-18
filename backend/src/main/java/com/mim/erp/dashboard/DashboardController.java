package com.mim.erp.dashboard;

import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/** The signed-in user's home-screen boxes (what they show depends on the role). */
@RestController
@RequestMapping("/api/dashboard")
public class DashboardController {

    private final DashboardService service;

    public DashboardController(DashboardService service) { this.service = service; }

    @GetMapping
    public Map<String, Object> dashboard() { return service.dashboard(); }

    public record WarehouseChoice(UUID warehouseId) {}

    /** Warehouse staff pick the warehouse they work in (blank = all). */
    @PutMapping("/my-warehouse")
    public Map<String, Object> myWarehouse(@RequestBody WarehouseChoice c) {
        service.setMyWarehouse(c.warehouseId());
        return service.dashboard();
    }
}
