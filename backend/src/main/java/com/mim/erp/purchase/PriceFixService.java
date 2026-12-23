package com.mim.erp.purchase;

import com.mim.erp.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * Goods received at an estimated price (the supplier had not given prices) get their real price when the bill is
 * entered. The difference per unit is added to the cost of the stock layer the goods came in on, and of every layer
 * made from it by a warehouse transfer; sales already made from those layers get the same change on their line cost,
 * so profit shows the real cost. In the books the part still in stock goes to Inventory and the part already gone
 * (sold, damaged, adjusted) to 5000. Each change is kept in {@code price_fix} so cancelling the bill puts it back.
 */
@Service
public class PriceFixService {

    /** One receipt line's price change: delta per unit, value = qty x delta (what the bill adds). */
    public record Change(UUID grnLineId, BigDecimal qty, BigDecimal oldPrice, BigDecimal newPrice) {
        BigDecimal delta() { return newPrice.subtract(oldPrice); }
        public BigDecimal value() { return qty.multiply(delta()).setScale(2, RoundingMode.HALF_UP); }
    }

    private final JdbcTemplate jdbc;

    public PriceFixService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** Does the receipt still have lines at an estimated price? */
    public boolean hasPending(UUID grnId) {
        Integer n = jdbc.queryForObject(
            "select count(*) from grn_line where grn_id = ? and price_pending and billed_price is null", Integer.class, grnId);
        return n != null && n > 0;
    }

    /** Check the bill prices of one receipt and return the lines whose price changes. */
    public List<Change> changes(UUID grnId, List<SupplierBillService.LinePrice> prices) {
        if (prices == null || prices.isEmpty()) return List.of();
        Map<UUID, Map<String, Object>> lines = new HashMap<>();
        for (Map<String, Object> r : jdbc.queryForList("""
                select gl.id, gl.qty_received, gl.unit_price, gl.price_pending, p.name, g.vat,
                       coalesce((select sum(rl.qty) from purchase_return_line rl where rl.grn_line_id = gl.id), 0) as returned,
                       coalesce(pl.free_product, false) as free
                from grn_line gl join goods_receipt g on g.id = gl.grn_id join product p on p.id = gl.received_product_id
                left join po_line pl on pl.id = gl.po_line_id
                where gl.grn_id = ?""", grnId))
            lines.put((UUID) r.get("id"), r);
        List<Change> out = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (SupplierBillService.LinePrice lp : prices) {
            Map<String, Object> l = lines.get(lp.grnLineId());
            if (l == null) throw new ApiException("A priced line is not on this goods receipt");
            if (!seen.add(lp.grnLineId())) throw new ApiException("A receipt line is priced twice");
            String name = (String) l.get("name");
            if (lp.price() == null || lp.price().signum() <= 0) {
                if (Boolean.TRUE.equals(l.get("free"))) continue;
                throw new ApiException("Enter the bill price of " + name);
            }
            BigDecimal price = lp.price().setScale(4, RoundingMode.HALF_UP);
            BigDecimal old = (BigDecimal) l.get("unit_price");
            if (price.compareTo(old) == 0) continue;
            if (Boolean.TRUE.equals(l.get("free"))) throw new ApiException(name + " came free - it has no price to change");
            if (((BigDecimal) l.get("returned")).signum() > 0)
                throw new ApiException("Some of " + name + " went back to the supplier, so its price can't change on the bill");
            if (((BigDecimal) l.get("vat")).signum() != 0)
                throw new ApiException("This receipt has input VAT - change its billed amount instead of line prices");
            out.add(new Change(lp.grnLineId(), (BigDecimal) l.get("qty_received"), old, price));
        }
        // lines at an estimate that were left at the estimate still count as priced
        for (Map<String, Object> l : lines.values())
            if (Boolean.TRUE.equals(l.get("price_pending")) && !seen.contains((UUID) l.get("id")))
                throw new ApiException("Enter the bill price of " + l.get("name"));
        return out;
    }

    /**
     * Apply the changes for a bill: layer and sale costs move by the price difference, every priced line of the
     * bill's receipts takes its real price. Returns the amount that belongs to stock still on hand.
     */
    public BigDecimal apply(UUID billId, List<Change> changes) {
        BigDecimal toStock = BigDecimal.ZERO;
        for (Change c : changes) {
            BigDecimal delta = c.delta();
            List<Map<String, Object>> layers = jdbc.queryForList("""
                with recursive chain as (
                    select id, qty_remaining from stock_layer where grn_line_id = ?
                    union all
                    select s.id, s.qty_remaining from stock_layer s join chain ch on s.source_layer_id = ch.id
                )
                select id, qty_remaining from chain""", c.grnLineId());
            BigDecimal onHand = BigDecimal.ZERO;
            for (Map<String, Object> l : layers) {
                UUID layerId = (UUID) l.get("id");
                jdbc.queryForList("select id from stock_layer where id = ? for update", UUID.class, layerId);
                onHand = onHand.add((BigDecimal) l.get("qty_remaining"));
                jdbc.update("update stock_layer set unit_cost = unit_cost + ? where id = ?", delta, layerId);
                jdbc.update("insert into price_fix (bill_id, grn_line_id, layer_id, delta) values (?,?,?,?)",
                    billId, c.grnLineId(), layerId, delta);
                for (UUID dcLine : jdbc.queryForList("select id from dc_line where stock_layer_id = ?", UUID.class, layerId)) {
                    jdbc.update("update dc_line set unit_cost = unit_cost + ? where id = ?", delta, dcLine);
                    jdbc.update("insert into price_fix (bill_id, grn_line_id, dc_line_id, delta) values (?,?,?,?)",
                        billId, c.grnLineId(), dcLine, delta);
                }
            }
            // never more than what came in (a sale return can put goods back into a layer)
            toStock = toStock.add(onHand.min(c.qty()).multiply(delta).setScale(2, RoundingMode.HALF_UP));
            jdbc.update("update grn_line set billed_price = ? where id = ?", c.newPrice(), c.grnLineId());
        }
        // every pending line of the billed receipts now has its real price (changed or confirmed)
        jdbc.update("""
            update grn_line gl set billed_price = coalesce(gl.billed_price, gl.unit_price), price_pending = false
            where gl.price_pending and gl.grn_id in (select bl.grn_id from supplier_bill_line bl where bl.bill_id = ?)""", billId);
        return toStock;
    }

    /** The bill was cancelled: costs go back to the estimate and the lines wait for a bill again. */
    public void undo(UUID billId) {
        jdbc.update("""
            update stock_layer s set unit_cost = s.unit_cost - f.delta from price_fix f
            where f.bill_id = ? and f.layer_id = s.id""", billId);
        jdbc.update("""
            update dc_line d set unit_cost = d.unit_cost - f.delta from price_fix f
            where f.bill_id = ? and f.dc_line_id = d.id""", billId);
        jdbc.update("""
            update grn_line gl set billed_price = null, price_pending = po.price_pending and not coalesce(pl.free_product, false)
            from goods_receipt g join purchase_order po on po.id = g.po_id, po_line pl
            where gl.grn_id = g.id and pl.id = gl.po_line_id
              and g.id in (select bl.grn_id from supplier_bill_line bl where bl.bill_id = ?)""", billId);
        jdbc.update("delete from price_fix where bill_id = ?", billId);
    }
}
