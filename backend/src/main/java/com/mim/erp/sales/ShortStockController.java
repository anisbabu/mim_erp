package com.mim.erp.sales;

import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Sales orders taken although the stock is not enough. Goods on hand are counted against the oldest orders first;
 * `short` is the part of a line's undelivered quantity that no stock is left for. A line leaves the report by itself
 * once stock arrives, or when the order is delivered, closed or cancelled.
 */
@RestController
@RequestMapping("/api/sales/reports/short-stock")
public class ShortStockController {

    private final JdbcTemplate jdbc;

    public ShortStockController(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /**
     * products: one row per product with its supplier, `short` in total, `onOrder` (open purchase orders) and `toOrder`
     * (short less on order); lines: the waiting order lines, oldest first. `value` is the sale value of the short part.
     * No cost prices here: the sales floor reads this report.
     */
    @GetMapping
    public Map<String, Object> report() {
        List<Map<String, Object>> lines = lines();
        Map<UUID, Map<String, Object>> products = new LinkedHashMap<>();   // oldest wait first, as the lines are
        Map<String, BigDecimal> shortByUnit = new TreeMap<>();
        BigDecimal value = BigDecimal.ZERO;
        LocalDate today = LocalDate.now();
        for (Map<String, Object> l : lines) {
            LocalDate date = ((java.sql.Date) l.get("orderDate")).toLocalDate();
            l.put("orderDate", date);
            l.put("days", Math.max(0, ChronoUnit.DAYS.between(date, today)));
            BigDecimal shortQty = (BigDecimal) l.get("short");
            Map<String, Object> p = products.computeIfAbsent((UUID) l.get("productId"), id -> {
                Map<String, Object> m = new LinkedHashMap<>();
                for (String key : List.of("productId", "sku", "product", "productBn", "unit", "onHand")) m.put(key, l.get(key));
                for (String key : List.of("supplier", "supplierBn", "supplierMobile", "onOrder")) m.put(key, l.remove(key));
                m.put("days", l.get("days"));
                m.put("short", BigDecimal.ZERO); m.put("value", BigDecimal.ZERO); m.put("orders", new HashSet<>());
                return m;
            });
            List.of("supplier", "supplierBn", "supplierMobile", "onOrder").forEach(l::remove);
            p.merge("short", shortQty, (a, b) -> ((BigDecimal) a).add((BigDecimal) b));
            p.merge("value", l.get("value"), (a, b) -> ((BigDecimal) a).add((BigDecimal) b));
            @SuppressWarnings("unchecked") Set<Object> orders = (Set<Object>) p.get("orders");
            orders.add(l.get("soId"));
            shortByUnit.merge(String.valueOf(l.get("unit")), shortQty, BigDecimal::add);
            value = value.add((BigDecimal) l.get("value"));
        }
        for (Map<String, Object> p : products.values()) {
            p.put("orders", ((Set<?>) p.get("orders")).size());
            p.put("toOrder", ((BigDecimal) p.get("short")).subtract((BigDecimal) p.get("onOrder")).max(BigDecimal.ZERO));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("productCount", products.size());
        out.put("toOrderCount", products.values().stream().filter(p -> ((BigDecimal) p.get("toOrder")).signum() > 0).count());
        out.put("orderCount", lines.stream().map(l -> l.get("soId")).distinct().count());
        out.put("customerCount", lines.stream().map(l -> l.get("customerId")).distinct().count());
        out.put("value", value);
        out.put("shortByUnit", shortByUnit);
        out.put("products", List.copyOf(products.values()));
        out.put("lines", lines);
        return out;
    }

    @GetMapping(value = "/pdf", produces = "application/pdf")
    public ResponseEntity<byte[]> pdf(@RequestParam(defaultValue = "en") String lang) {
        boolean bn = "bn".equalsIgnoreCase(lang);
        return ResponseEntity.ok().header("Content-Disposition",
            "inline; filename=\"insufficient-stock" + (bn ? "-bn" : "") + ".pdf\"").body(ShortStockPdf.render(report(), bn));
    }

    private List<Map<String, Object>> lines() {
        return jdbc.queryForList("""
            with pend as (
              select so.id so_id, so.so_no, so.order_date, so.created_at, so.customer_id, so.salesperson_id,
                     sl.product_id, sl.line_no, sl.qty, sl.qty_pending, sl.unit_price, sl.discount_amt,
                     sum(sl.qty_pending) over (partition by sl.product_id
                       order by so.order_date, so.created_at, so.so_no, sl.line_no, sl.id) upto
              from so_line sl join sales_order so on so.id = sl.so_id
              where sl.qty_pending > 0 and so.status <> 'CANCELLED'
            ), oh as (
              select product_id, sum(qty_remaining) qty from stock_layer group by product_id
            ), oo as (
              select pl.product_id, sum(pl.qty_balance) qty from po_line pl join purchase_order po on po.id = pl.po_id
              where po.status = 'OPEN' and pl.qty_balance > 0 group by pl.product_id
            )
            select r.*, round(r."short" * r.net_price, 2) "value" from (
              select d.so_id "soId", d.so_no "soNo", d.order_date "orderDate",
                     c.id "customerId", c.name "customer", c.name_bn "customerBn", c.mobile "mobile",
                     coalesce(nullif(u.full_name, ''), u.username) "salesperson",
                     p.id "productId", p.sku "sku", coalesce(nullif(p.full_name, ''), p.name) "product", p.name_bn "productBn", p.unit "unit",
                     s.name "supplier", s.name_bn "supplierBn", s.mobile "supplierMobile",
                     d.qty "ordered", d.qty - d.qty_pending "delivered", d.qty_pending "pending",
                     coalesce(oh.qty, 0) "onHand", coalesce(oo.qty, 0) "onOrder",
                     least(d.qty_pending, d.upto - coalesce(oh.qty, 0)) "short",
                     d.unit_price - coalesce(d.discount_amt, 0) / d.qty net_price,
                     d.created_at, d.line_no
              from pend d
              join product p on p.id = d.product_id and not p.is_service
              join customer c on c.id = d.customer_id
              left join supplier s on s.id = p.supplier_id
              left join app_user u on u.id = d.salesperson_id
              left join oh on oh.product_id = d.product_id
              left join oo on oo.product_id = d.product_id
              where d.upto > coalesce(oh.qty, 0)
            ) r
            order by r."orderDate", r.created_at, r."soNo", r.line_no
            """);
    }
}
