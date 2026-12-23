package com.mim.erp.inventory;

import com.mim.erp.accounting.AccountingService;
import com.mim.erp.accounting.AccountingService.Leg;
import com.mim.erp.common.ApiException;
import com.mim.erp.common.DocNumberService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Stock adjustments:
 *   DAMAGE   — write off qty from a warehouse at FIFO cost: Dr Inventory Loss / Cr Inventory
 *   COUNT    — correct a physical count, either way:
 *              less found (from warehouse) posted like DAMAGE;
 *              more found (to warehouse) adds a cost layer: Dr Inventory / Cr Inventory Loss
 *   TRANSFER — move qty between warehouses at the SAME cost layers (no P&L impact)
 */
@Service
public class StockAdjustmentService {

    private final StockAdjustmentRepository repo;
    private final InventoryService inventory;
    private final StockLayerRepository layers;
    private final AccountingService accounting;
    private final DocNumberService docNo;

    public StockAdjustmentService(StockAdjustmentRepository repo, InventoryService inventory, StockLayerRepository layers,
                                  AccountingService accounting, DocNumberService docNo) {
        this.repo = repo; this.inventory = inventory; this.layers = layers;
        this.accounting = accounting; this.docNo = docNo;
    }

    @Transactional
    public StockAdjustment adjust(String type, UUID productId, UUID fromWarehouseId,
                                  UUID toWarehouseId, BigDecimal qty, String reason, BigDecimal unitCost) {
        if (qty == null || qty.signum() <= 0)
            throw new ApiException("Adjustment quantity must be positive");

        StockAdjustment adj = new StockAdjustment();
        adj.setAdjNo(docNo.nextHash("ADJ", "ADJ"));
        adj.setType(type);
        adj.setProductId(productId);
        adj.setFromWarehouseId(fromWarehouseId);
        adj.setToWarehouseId(toWarehouseId);
        adj.setQty(qty);
        adj.setReason(reason);
        adj.setAdjDate(LocalDate.now());
        // validate the type before saving, then save so movements and journals carry the id
        if (!List.of("DAMAGE", "COUNT", "TRANSFER").contains(type))
            throw new ApiException("Unknown adjustment type: " + type);
        adj = repo.save(adj);

        if ("COUNT".equals(type) && toWarehouseId != null) {
            if (fromWarehouseId != null)
                throw new ApiException("A count either adds to or takes from one warehouse, not both");
            countIncrease(adj, unitCost);
            return adj;
        }

        switch (type) {
            case "DAMAGE", "COUNT" -> {
                if (fromWarehouseId == null)
                    throw new ApiException("Select the warehouse to adjust from");
                var consumed = inventory.consumeFifo(productId, fromWarehouseId, qty, type, adj.getId());
                BigDecimal cost = consumed.stream().map(c -> c.cost())
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
                accounting.post(adj.getAdjDate(),
                    type + " write-off " + adj.getAdjNo(), "ADJUSTMENT", adj.getId(),
                    List.of(Leg.debit("5100", cost), Leg.credit("1200", cost)));
            }
            case "TRANSFER" -> {
                if (fromWarehouseId == null || toWarehouseId == null)
                    throw new ApiException("Transfer needs both source and destination warehouses");
                if (fromWarehouseId.equals(toWarehouseId))
                    throw new ApiException("Source and destination warehouses must differ");
                // consume from source, recreate layers in destination at same cost+date
                var consumed = inventory.consumeFifo(productId, fromWarehouseId, qty, "TRANSFER_OUT", adj.getId());
                for (var c : consumed) {
                    var in = inventory.addLayer(productId, toWarehouseId, null,
                        c.qty(), c.unitCost(), c.receivedDate(),
                        adj.getAdjDate(), "TRANSFER_IN", adj.getId());
                    in.setSourceLayerId(c.stockLayerId());   // a later price fix follows the stock here
                    layers.save(in);
                }
                // no journal entry: inventory value unchanged, just relocated
            }
            default -> throw new ApiException("Unknown adjustment type: " + type);
        }
        return adj;
    }

    /** More found than the books say: new stock at the given cost, else the product's latest known cost. */
    private void countIncrease(StockAdjustment adj, BigDecimal unitCost) {
        BigDecimal cost = unitCost != null ? unitCost : lastCost(adj.getProductId(), adj.getToWarehouseId());
        if (cost == null || cost.signum() <= 0)
            throw new ApiException("Enter the unit cost of the added stock");
        inventory.addLayer(adj.getProductId(), adj.getToWarehouseId(), null, adj.getQty(), cost,
            adj.getAdjDate(), adj.getAdjDate(), "COUNT", adj.getId());
        BigDecimal value = adj.getQty().multiply(cost);
        accounting.post(adj.getAdjDate(), "COUNT increase " + adj.getAdjNo(), "ADJUSTMENT", adj.getId(),
            List.of(Leg.debit("1200", value), Leg.credit("5100", value)));
    }

    /** Latest cost paid for a product: this warehouse first, then any other; null when it never had a cost. */
    public BigDecimal lastCost(UUID productId, UUID warehouseId) {
        return layers.lastCost(productId, warehouseId);
    }
}
