package com.mim.erp.inventory;

import org.springframework.web.bind.annotation.*;
import java.math.BigDecimal;
import java.util.UUID;

@RestController
@RequestMapping("/api/inventory/adjustments")
public class StockAdjustmentController {

    private final StockAdjustmentService service;

    public StockAdjustmentController(StockAdjustmentService service) { this.service = service; }

    public record AdjustRequest(String type, UUID productId, UUID fromWarehouseId,
                                UUID toWarehouseId, BigDecimal qty, String reason, BigDecimal unitCost) {}

    @PostMapping
    public StockAdjustment adjust(@RequestBody AdjustRequest req) {
        return service.adjust(req.type(), req.productId(), req.fromWarehouseId(),
            req.toWarehouseId(), req.qty(), req.reason(), req.unitCost());
    }

    public record LastCost(BigDecimal unitCost) {}

    /** Suggested cost when a count adds stock; null when the product never had one. */
    @GetMapping("/last-cost")
    public LastCost lastCost(@RequestParam UUID productId, @RequestParam UUID warehouseId) {
        return new LastCost(service.lastCost(productId, warehouseId));
    }
}
