package com.mim.erp.inventory;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Stock reports that look beyond stock_layer:
 *   status   — on hand vs committed (sold, not yet picked up) vs on order (due from suppliers)
 *   committed — which customers are waiting for a product
 *   summary  — opening / inward / outward / closing over a period, from stock_movement
 */
@Service
public class StockReportService {

    private final JdbcTemplate jdbc;

    public StockReportService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record StatusRow(UUID productId, BigDecimal onHand, BigDecimal committed,
                            BigDecimal available, BigDecimal onOrder, BigDecimal value) {}

    public record CommittedRow(UUID soId, String soNo, LocalDate orderDate,
                               UUID customerId, String customerName, BigDecimal qtyPending) {}

    public record SummaryRow(UUID productId, String productGroup,
                             BigDecimal openingQty, BigDecimal openingValue,
                             BigDecimal inwardQty, BigDecimal inwardValue,
                             BigDecimal outwardQty, BigDecimal outwardValue,
                             BigDecimal closingQty, BigDecimal closingValue) {}

    /** Per product: on hand, committed to customers, available (= on hand - committed), on order. */
    public List<StatusRow> status() {
        return jdbc.query("""
            with oh as (
              select product_id, sum(qty_remaining) qty, sum(qty_remaining * unit_cost) val
              from stock_layer where qty_remaining > 0 group by product_id
            ), cm as (
              select sl.product_id, sum(sl.qty_pending) qty
              from so_line sl join sales_order so on so.id = sl.so_id join product sp on sp.id = sl.product_id and not sp.is_service
              where sl.qty_pending > 0 and so.status <> 'CANCELLED' group by sl.product_id
            ), oo as (
              select pl.product_id, sum(pl.qty_balance) qty
              from po_line pl join purchase_order po on po.id = pl.po_id
              where po.status = 'OPEN' and pl.qty_balance > 0 group by pl.product_id
            )
            select p.id, coalesce(oh.qty,0) on_hand, coalesce(cm.qty,0) committed,
                   coalesce(oo.qty,0) on_order, coalesce(oh.val,0) val
            from product p
            left join oh on oh.product_id = p.id
            left join cm on cm.product_id = p.id
            left join oo on oo.product_id = p.id
            where oh.product_id is not null or cm.product_id is not null or oo.product_id is not null
            """, (rs, i) -> {
                BigDecimal onHand = rs.getBigDecimal("on_hand");
                BigDecimal committed = rs.getBigDecimal("committed");
                return new StatusRow(rs.getObject("id", UUID.class), onHand, committed,
                    onHand.subtract(committed), rs.getBigDecimal("on_order"), rs.getBigDecimal("val"));
            });
    }

    /** Open sales-order lines still waiting for this product, oldest first. */
    public List<CommittedRow> committed(UUID productId) {
        return jdbc.query("""
            select so.id, so.so_no, so.order_date, c.id cust_id, c.name cust_name, sum(sl.qty_pending) qty
            from so_line sl
            join sales_order so on so.id = sl.so_id
            join customer c on c.id = so.customer_id
            where sl.product_id = ? and sl.qty_pending > 0 and so.status <> 'CANCELLED'
            group by so.id, so.so_no, so.order_date, c.id, c.name
            order by so.order_date, so.created_at, so.so_no
            """, (rs, i) -> new CommittedRow(rs.getObject("id", UUID.class), rs.getString("so_no"),
                rs.getObject("order_date", LocalDate.class), rs.getObject("cust_id", UUID.class),
                rs.getString("cust_name"), rs.getBigDecimal("qty")), productId);
    }

    /**
     * Opening / inward / outward / closing per product for [from, to].
     * Company-wide (warehouseId null) ignores transfers in the in/out columns, since
     * they only move stock between our own warehouses; per-warehouse includes them.
     */
    public List<SummaryRow> summary(LocalDate from, LocalDate to, UUID warehouseId) {
        String counted = warehouseId == null ? "m.type not in ('TRANSFER_IN','TRANSFER_OUT')" : "true";
        String whFilter = warehouseId == null ? "" : "and m.warehouse_id = ?::uuid";
        List<Object> args = new ArrayList<>(List.of(from.toString(), to.toString()));
        if (warehouseId != null) args.add(warehouseId.toString());

        String sql = """
            with prm as (select ?::date d_from, ?::date d_to)
            select m.product_id, g.name as product_group,
              sum(case when m.move_date < prm.d_from then m.qty else 0 end) open_qty,
              sum(case when m.move_date < prm.d_from then m.qty * m.unit_cost else 0 end) open_val,
              sum(case when m.move_date >= prm.d_from and m.qty > 0 and %1$s then m.qty else 0 end) in_qty,
              sum(case when m.move_date >= prm.d_from and m.qty > 0 and %1$s then m.qty * m.unit_cost else 0 end) in_val,
              sum(case when m.move_date >= prm.d_from and m.qty < 0 and %1$s then -m.qty else 0 end) out_qty,
              sum(case when m.move_date >= prm.d_from and m.qty < 0 and %1$s then -m.qty * m.unit_cost else 0 end) out_val,
              sum(m.qty) close_qty, sum(m.qty * m.unit_cost) close_val
            from stock_movement m
            cross join prm
            join product p on p.id = m.product_id
            left join product_group g on g.id = p.product_group_id
            where m.move_date <= prm.d_to %2$s
            group by m.product_id, g.name
            having sum(abs(m.qty)) > 0
            order by g.name nulls last, m.product_id
            """.formatted(counted, whFilter);

        return jdbc.query(sql, (rs, i) -> new SummaryRow(
            rs.getObject("product_id", UUID.class), rs.getString("product_group"),
            rs.getBigDecimal("open_qty"), rs.getBigDecimal("open_val"),
            rs.getBigDecimal("in_qty"), rs.getBigDecimal("in_val"),
            rs.getBigDecimal("out_qty"), rs.getBigDecimal("out_val"),
            rs.getBigDecimal("close_qty"), rs.getBigDecimal("close_val")), args.toArray());
    }

    /** Quantity per product and warehouse at the end of a day, from stock_movement (zero rows left out). */
    public record LocationQty(UUID productId, UUID warehouseId, BigDecimal qty) {}

    public List<LocationQty> multiLocation(LocalDate asOf) {
        return jdbc.query("""
            select product_id, warehouse_id, sum(qty) qty from stock_movement
            where move_date <= ? group by product_id, warehouse_id having sum(qty) <> 0
            """, (rs, i) -> new LocationQty((UUID) rs.getObject("product_id"), (UUID) rs.getObject("warehouse_id"),
                rs.getBigDecimal("qty")), asOf);
    }

    /** One stock movement on the store ledger: who it was with, the document and the quantity at cost. */
    public record LedgerLine(UUID productId, LocalDate date, String type, String refNo, String party, String partyBn,
                             String warehouse, String warehouseBn, String otherWarehouse, String otherWarehouseBn,
                             String reason, BigDecimal qty, BigDecimal unitCost) {}
    public record Opening(UUID productId, BigDecimal qty, BigDecimal value) {}
    public record StoreLedger(List<Opening> openings, List<LedgerLine> lines) {}

    /** Store ledger of one product, or of every product of a type (BOARD / HARDWARE) when productId is null;
     *  one warehouse or all. Openings are per product before {@code from}; then every movement up to {@code to}. */
    public StoreLedger storeLedger(UUID productId, String productType, UUID warehouseId, LocalDate from, LocalDate to) {
        String scope = productId != null ? " and m.product_id = ?"
            : productType != null ? " and m.product_id in (select id from product where type = ?)" : "";
        String wh = warehouseId == null ? "" : " and m.warehouse_id = ?";
        List<Object> args = new ArrayList<>();
        if (productId != null) args.add(productId); else if (productType != null) args.add(productType);
        if (warehouseId != null) args.add(warehouseId);
        args.add(from);
        List<Opening> openings = jdbc.query("select m.product_id, sum(m.qty) q, sum(m.qty * m.unit_cost) v from stock_movement m "
            + "where true" + scope + wh + " and m.move_date < ? group by m.product_id having sum(m.qty) <> 0 or sum(m.qty * m.unit_cost) <> 0",
            (rs, i) -> new Opening((UUID) rs.getObject("product_id"), rs.getBigDecimal("q"), rs.getBigDecimal("v")), args.toArray());
        args.add(to);
        List<LedgerLine> lines = jdbc.query("""
            select m.product_id, m.move_date, m.type, m.qty, m.unit_cost, w.name wh, w.name_bn wh_bn, wo.name ow, wo.name_bn ow_bn, a.reason,
                   coalesce(g.grn_no, d.dc_no, sr.return_no, pr.return_no, a.adj_no) ref_no,
                   coalesce(sup.name, cu.name, cu2.name, sup2.name) party,
                   coalesce(sup.name_bn, cu.name_bn, cu2.name_bn, sup2.name_bn) party_bn
            from stock_movement m
            join warehouse w on w.id = m.warehouse_id
            left join goods_receipt g on m.type = 'GRN' and g.id = m.ref_id
            left join purchase_order po on po.id = g.po_id
            left join supplier sup on sup.id = po.supplier_id
            left join delivery_challan d on m.type = 'SALE' and d.id = m.ref_id
            left join customer cu on cu.id = d.customer_id
            left join sales_return sr on m.type = 'SALE_RETURN' and sr.id = m.ref_id
            left join customer cu2 on cu2.id = sr.customer_id
            left join purchase_return pr on m.type = 'PURCHASE_RETURN' and pr.id = m.ref_id
            left join supplier sup2 on sup2.id = pr.supplier_id
            left join stock_adjustment a on m.type in ('COUNT', 'DAMAGE', 'TRANSFER_IN', 'TRANSFER_OUT') and a.id = m.ref_id
            left join warehouse wo on wo.id = case m.type when 'TRANSFER_IN' then a.from_warehouse_id
                                                          when 'TRANSFER_OUT' then a.to_warehouse_id end
            where true""" + scope + wh + """
             and m.move_date between ? and ?
            order by m.product_id, m.move_date, m.created_at, m.id
            """, (rs, i) -> new LedgerLine((UUID) rs.getObject("product_id"), rs.getObject("move_date", LocalDate.class), rs.getString("type"),
                rs.getString("ref_no"), rs.getString("party"), rs.getString("party_bn"),
                rs.getString("wh"), rs.getString("wh_bn"), rs.getString("ow"), rs.getString("ow_bn"),
                rs.getString("reason"), rs.getBigDecimal("qty"), rs.getBigDecimal("unit_cost")), args.toArray());
        return new StoreLedger(openings, lines);
    }
}
