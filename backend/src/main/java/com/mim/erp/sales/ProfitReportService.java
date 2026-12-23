package com.mim.erp.sales;

import com.mim.erp.common.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

/**
 * Sales profit: what was sold in a period (goods that left on a token / challan, by challan date), grouped by
 * product, customer, shop, salesperson or supplier, with sales amount (price less discount), cost (FIFO cost of the stock,
 * or what we pay the outside vendor for a service line), profit and profit % of sales.
 * Sales returns dated in the period are taken off, at the price and cost they went out at.
 * Transport and lifting are not in it: they are not product sales.
 */
@Service
public class ProfitReportService {

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    /** Group key, label and Bangla label for each way of grouping. */
    private static final Map<String, String[]> BY = Map.of(
        "product",     new String[]{"p.id", "p.name", "p.name_bn", "p.sku"},
        "customer",    new String[]{"c.id", "c.name", "c.name_bn", "c.code"},
        "shop",        new String[]{"s.id", "s.name", "s.name_bn", "s.code"},
        "salesperson", new String[]{"u.id", "coalesce(u.full_name, u.username)", "u.full_name_bn", "u.username"},
        "supplier",    new String[]{"sp.id", "sp.name", "sp.name_bn", "sp.code"});

    /**
     * Who we bought a sold line from: the outside vendor of a service line, else the supplier on the purchase order
     * the stock came in on, else (opening stock with no purchase) the product's usual supplier.
     */
    private static final String SUP = """
        coalesce(l.service_supplier_id,
        (select po.supplier_id from stock_layer sl join grn_line gl on gl.id = sl.grn_line_id
         join goods_receipt gr on gr.id = gl.grn_id join purchase_order po on po.id = gr.po_id
         where sl.id = l.stock_layer_id),
        pr.supplier_id)""";

    private final JdbcTemplate jdbc;

    public ProfitReportService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** kind: all, cash (walk-in customers, type INDIVIDUAL) or credit (party customers, type PARTY). */
    public Map<String, Object> report(LocalDate from, LocalDate to, String by, String kind) {
        if (to.isBefore(from)) throw new ApiException("'To' date is before 'From' date");
        String[] g = BY.get(by == null ? "product" : by);
        if (g == null) throw new ApiException("Group by product, customer, shop, salesperson or supplier");
        String type = switch (kind == null ? "all" : kind) {
            case "cash" -> " and c.type = 'INDIVIDUAL'";
            case "credit" -> " and c.type = 'PARTY'";
            case "all" -> "";
            default -> throw new ApiException("Customer kind is all, cash or credit");
        };

        // one row per sold line (+) and per returned line (-), then grouped
        List<Map<String, Object>> rows = jdbc.queryForList("""
            with x as (
                select d.id as dc_id, d.shop_id, d.customer_id, coalesce(d.salesperson_id, o.salesperson_id) as sp_id,
                       l.product_id, l.qty, l.qty * l.unit_price - coalesce(l.discount_amt, 0) as amount,
                       l.qty * coalesce(l.unit_cost, 0) as cost,
                       %1$s as sup_id
                from dc_line l
                join product pr on pr.id = l.product_id
                join delivery_challan d on d.id = l.dc_id
                left join sales_order o on o.id = d.so_id
                where d.challan_date between ?::date and ?::date
                  and d.status <> 'CANCELLED' and (o.id is null or o.status <> 'CANCELLED')
                union all
                select d.id, d.shop_id, d.customer_id, coalesce(d.salesperson_id, o.salesperson_id),
                       rl.product_id, -rl.qty, -rl.qty * rl.unit_price, -rl.qty * coalesce(rl.unit_cost, 0),
                       %1$s
                from sales_return_line rl
                join sales_return r on r.id = rl.return_id
                join dc_line l on l.id = rl.dc_line_id
                join product pr on pr.id = l.product_id
                join delivery_challan d on d.id = l.dc_id
                left join sales_order o on o.id = d.so_id
                where r.return_date between ?::date and ?::date
            )
            select %2$s as id, %3$s as name, %4$s as name_bn, %5$s as code,
                   sum(x.qty) as qty, count(distinct x.dc_id) as tokens,
                   round(sum(x.amount), 2) as amount, round(sum(x.cost), 2) as cost
            from x
            join product p on p.id = x.product_id
            left join customer c on c.id = x.customer_id
            left join shop s on s.id = x.shop_id
            left join app_user u on u.id = x.sp_id
            left join supplier sp on sp.id = x.sup_id
            where true%6$s
            group by 1, 2, 3, 4
            order by sum(x.amount) - sum(x.cost) desc
            """.formatted(SUP, g[0], g[1], g[2], g[3], type),
            from.toString(), to.toString(), from.toString(), to.toString());

        BigDecimal totAmt = BigDecimal.ZERO, totCost = BigDecimal.ZERO;
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            BigDecimal amt = (BigDecimal) r.get("amount"), cost = (BigDecimal) r.get("cost");
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.get("id"));
            m.put("name", r.get("name") == null ? "—" : r.get("name"));
            m.put("nameBn", r.get("name_bn"));
            m.put("code", r.get("code"));
            m.put("qty", r.get("qty"));
            m.put("tokens", r.get("tokens"));
            m.put("amount", amt);
            m.put("cost", cost);
            m.put("profit", amt.subtract(cost));
            m.put("profitPct", pct(amt.subtract(cost), amt));
            out.add(m);
            totAmt = totAmt.add(amt);
            totCost = totCost.add(cost);
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("from", from.toString());
        res.put("to", to.toString());
        res.put("by", by == null ? "product" : by);
        res.put("kind", kind == null ? "all" : kind);
        res.put("rows", out);
        res.put("amount", totAmt);
        res.put("cost", totCost);
        res.put("profit", totAmt.subtract(totCost));
        res.put("profitPct", pct(totAmt.subtract(totCost), totAmt));
        return res;
    }

    /** Profit as a percent of sales; null when nothing was sold. */
    static BigDecimal pct(BigDecimal profit, BigDecimal amount) {
        return amount.signum() == 0 ? null : profit.multiply(HUNDRED).divide(amount, 2, RoundingMode.HALF_UP);
    }
}
