package com.mim.erp.purchase;

import com.mim.erp.auth.AuthPrincipal;
import com.mim.erp.common.ApiException;
import com.mim.erp.inventory.InventoryService;
import com.mim.erp.inventory.StockAdjustmentService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Supplier gives a challan, no prices: goods come in at an estimate, some are sold and some moved to another
 * warehouse, then the bill brings the real price. Stock still on hand gets the real cost (Inventory), what was sold
 * goes to 5000, sales lines get the real cost; cancelling the bill puts it all back.
 */
@SpringBootTest
@Testcontainers
class PricePendingTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired PurchaseService purchase;
    @Autowired PurchaseReturnService returns;
    @Autowired SupplierBillService supplierBills;
    @Autowired InventoryService inventory;
    @Autowired StockAdjustmentService adjustments;
    @Autowired ChallanReceiptService challans;
    @Autowired JdbcTemplate jdbc;

    private static final LocalDate TODAY = LocalDate.now();
    private UUID supplier, warehouse, warehouse2, product;

    @BeforeEach
    void setUp() {
        Integer fy = jdbc.queryForObject("select count(*) from financial_year where is_current and ?::date between start_date and end_date",
            Integer.class, TODAY.toString());
        if (fy == null || fy == 0) {
            int y = TODAY.getMonthValue() >= 7 ? TODAY.getYear() : TODAY.getYear() - 1;
            jdbc.update("update financial_year set is_current = false");
            jdbc.update("insert into financial_year (name, start_date, end_date, is_current) values (?,?,?,true) "
                + "on conflict (name) do update set is_current = true", y + "-" + (y + 1), LocalDate.of(y, 7, 1), LocalDate.of(y + 1, 6, 30));
        }
        String k = UUID.randomUUID().toString().substring(0, 8);
        supplier = UUID.randomUUID();
        jdbc.update("insert into supplier (id, code, name, credit_days) values (?,?,?,15)", supplier, "S" + k, "Challan supplier");
        warehouse = UUID.randomUUID();
        jdbc.update("insert into warehouse (id, code, name) values (?,?,?)", warehouse, "W" + k, "WH ONE");
        warehouse2 = UUID.randomUUID();
        jdbc.update("insert into warehouse (id, code, name) values (?,?,?)", warehouse2, "X" + k, "WH TWO");
        product = UUID.randomUUID();
        jdbc.update("insert into product (id, sku, name, type, supplier_id) values (?,?,?, 'HARDWARE', ?)", product, "P" + k, "Board", supplier);
        UUID user = UUID.randomUUID();
        jdbc.update("insert into app_user (id, username, password_hash, role) values (?,?,?, 'ADMIN')", user, "t" + k, "x");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            new AuthPrincipal(user, "t" + k, "ADMIN", "Test"), null, List.of()));
    }

    @AfterEach
    void clearAuth() { SecurityContextHolder.clearContext(); }

    private static BigDecimal bd(String s) { return new BigDecimal(s); }

    /** Price not given: 10 at an estimate of 100. */
    private PurchaseOrder pendingPo() {
        return purchase.createPo(new PurchaseDtos.CreatePoRequest(supplier, null, null, List.of(
            new PurchaseDtos.CreatePoLine(product, bd("10"), bd("100"), false)), TODAY, true));
    }

    private GoodsReceipt receive(PurchaseOrder po) {
        return purchase.receive(po.getId(), new PurchaseDtos.ReceiveRequest(warehouse,
            List.of(new PurchaseDtos.ReceiveLine(po.getLines().get(0).getId(), bd("10"), null, null)),
            null, null, null, null, null, null, null, null, null, "CH-77"));
    }

    private UUID grnLine(GoodsReceipt g) {
        return jdbc.queryForObject("select id from grn_line where grn_id = ?", UUID.class, g.getId());
    }

    /** Sell qty out of the first warehouse and record it as a challan line, like a real delivery. */
    private UUID sell(String qty) {
        var used = inventory.consumeFifo(product, warehouse, bd(qty), "SALE", UUID.randomUUID());
        String k = UUID.randomUUID().toString().substring(0, 8);
        UUID shop = UUID.randomUUID(), customer = UUID.randomUUID(), dc = UUID.randomUUID(), line = UUID.randomUUID();
        jdbc.update("insert into shop (id, code, name, primary_line) values (?,?,?, 'BOARD')", shop, "H" + k, "Shop");
        jdbc.update("insert into customer (id, code, name, type) values (?,?,?, 'INDIVIDUAL')", customer, "C" + k, "Walk in");
        jdbc.update("insert into delivery_challan (id, dc_no, token_no, shop_id, customer_id, warehouse_id) values (?,?,?,?,?,?)",
            dc, "DC" + k, "TN" + k, shop, customer, warehouse);
        jdbc.update("insert into dc_line (id, dc_id, product_id, stock_layer_id, qty, unit_cost, unit_price) values (?,?,?,?,?,?,150)",
            line, dc, product, used.get(0).stockLayerId(), bd(qty), used.get(0).unitCost());
        return line;
    }

    private BigDecimal account(Map<String, Object> bill, String code) {
        return jdbc.queryForObject("""
            select coalesce(sum(jl.debit - jl.credit), 0) from journal_line jl join account a on a.id = jl.account_id
            join supplier_bill b on b.journal_id = jl.journal_id where b.id = ? and a.code = ?
        """, BigDecimal.class, bill.get("id"), code);
    }

    private BigDecimal stockValue() {
        return jdbc.queryForObject("select coalesce(sum(qty_remaining * unit_cost), 0) from stock_layer where product_id = ?",
            BigDecimal.class, product);
    }

    @Test
    void estimateThenBillFixesStockAndSales() {
        PurchaseOrder po = pendingPo();
        GoodsReceipt g = receive(po);
        assertThat(g.getSupplierChallanNo()).isEqualTo("CH-77");
        UUID gl = grnLine(g);
        assertThat(jdbc.queryForObject("select price_pending from grn_line where id = ?", Boolean.class, gl)).isTrue();
        assertThat(jdbc.queryForObject("select price_pending_lines from po_progress where po_id = ?", Long.class, po.getId())).isEqualTo(1L);
        assertThat(supplierBills.isBilled(g.getId())).isFalse();

        UUID sold = sell("4");
        adjustments.adjust("TRANSFER", product, warehouse, warehouse2, bd("2"), "move", null);
        assertThat(stockValue()).isEqualByComparingTo("600");   // 6 left at the estimate

        // the bill must price every pending line; a total alone is refused, and a return waits for the bill
        assertThatThrownBy(() -> supplierBills.create(new SupplierBillService.CreateRequest("INV-1", TODAY, null, null,
            List.of(new SupplierBillService.Line(g.getId(), bd("1100")))))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> returns.create(new PurchaseReturnService.CreateRequest(g.getId(), "bad", null, TODAY, null,
            List.of(new PurchaseReturnService.Line(gl, bd("1")))))).isInstanceOf(ApiException.class);

        Map<String, Object> bill = supplierBills.create(new SupplierBillService.CreateRequest("INV-1", TODAY, null, null,
            List.of(new SupplierBillService.Line(g.getId(), null, List.of(new SupplierBillService.LinePrice(gl, bd("110")))))));

        assertThat((BigDecimal) bill.get("total")).isEqualByComparingTo("1100");
        assertThat(account(bill, "2010")).isEqualByComparingTo("1000");
        assertThat(account(bill, "1200")).isEqualByComparingTo("60");    // 6 still in stock x 10
        assertThat(account(bill, "5000")).isEqualByComparingTo("40");    // 4 sold x 10
        assertThat(stockValue()).isEqualByComparingTo("660");            // both warehouses at 110
        assertThat(jdbc.queryForObject("select unit_cost from stock_layer where product_id = ? and warehouse_id = ?",
            BigDecimal.class, product, warehouse2)).isEqualByComparingTo("110");
        assertThat(jdbc.queryForObject("select unit_cost from dc_line where id = ?", BigDecimal.class, sold)).isEqualByComparingTo("110");
        assertThat(jdbc.queryForObject("select price_pending from grn_line where id = ?", Boolean.class, gl)).isFalse();
        assertThat(jdbc.queryForObject("select billed_price from grn_line where id = ?", BigDecimal.class, gl)).isEqualByComparingTo("110");
        assertThat(jdbc.queryForObject("select price_pending_lines from po_progress where po_id = ?", Long.class, po.getId())).isZero();

        // cancel: everything goes back to the estimate and waits for a bill again
        supplierBills.cancel((UUID) bill.get("id"), new SupplierBillService.CancelRequest("wrong price"));
        assertThat(stockValue()).isEqualByComparingTo("600");
        assertThat(jdbc.queryForObject("select unit_cost from dc_line where id = ?", BigDecimal.class, sold)).isEqualByComparingTo("100");
        assertThat(jdbc.queryForObject("select price_pending from grn_line where id = ?", Boolean.class, gl)).isTrue();
        assertThat(jdbc.queryForObject("select price_pending_lines from po_progress where po_id = ?", Long.class, po.getId())).isEqualTo(1L);
    }

    @Test
    void challanFirstMakesPendingInvoiceAndStock() {
        // never bought before and no estimate: refused
        assertThatThrownBy(() -> challans.create(new ChallanReceiptService.Request(supplier, "CH-1", TODAY, warehouse, null,
            List.of(new ChallanReceiptService.Line(product, bd("5"), null, false))))).isInstanceOf(ApiException.class);
        // no challan no: refused
        assertThatThrownBy(() -> challans.create(new ChallanReceiptService.Request(supplier, " ", TODAY, warehouse, null,
            List.of(new ChallanReceiptService.Line(product, bd("5"), bd("100"), false))))).isInstanceOf(ApiException.class);

        Map<String, Object> r = challans.create(new ChallanReceiptService.Request(supplier, "CH-1", TODAY, warehouse, null,
            List.of(new ChallanReceiptService.Line(product, bd("5"), bd("100"), false))));
        UUID po = (UUID) r.get("poId");
        assertThat((String) r.get("poNo")).startsWith("PI");
        assertThat(jdbc.queryForObject("select price_pending from purchase_order where id = ?", Boolean.class, po)).isTrue();
        // everything received; it stays open until the supplier's invoice and prices are entered
        assertThat(jdbc.queryForObject("select status from purchase_order where id = ?", String.class, po)).isEqualTo("OPEN");
        assertThat(jdbc.queryForObject("select sum(qty_received) from grn_line gl join goods_receipt g on g.id = gl.grn_id where g.po_id = ?",
            BigDecimal.class, po)).isEqualByComparingTo("5");
        assertThat(jdbc.queryForObject("select supplier_challan_no from goods_receipt where po_id = ?", String.class, po)).isEqualTo("CH-1");
        assertThat(stockValue()).isEqualByComparingTo("500");
        assertThat(jdbc.queryForObject("select price_pending_lines from po_progress where po_id = ?", Long.class, po)).isEqualTo(1L);

        // same challan of the same supplier twice: refused
        assertThatThrownBy(() -> challans.create(new ChallanReceiptService.Request(supplier, "ch-1", TODAY, warehouse, null,
            List.of(new ChallanReceiptService.Line(product, bd("1"), bd("100"), false))))).isInstanceOf(ApiException.class);
        // next challan: the estimate defaults to the last purchase price
        Map<String, Object> r2 = challans.create(new ChallanReceiptService.Request(supplier, "CH-2", TODAY, warehouse, null,
            List.of(new ChallanReceiptService.Line(product, bd("2"), null, false))));
        assertThat((BigDecimal) r2.get("value")).isEqualByComparingTo("200");
    }

    @Test
    void pendingOrderNeedsAnEstimateAndNoBillAtReceipt() {
        assertThatThrownBy(() -> purchase.createPo(new PurchaseDtos.CreatePoRequest(supplier, null, null, List.of(
            new PurchaseDtos.CreatePoLine(product, bd("5"), null, false)), TODAY, true))).isInstanceOf(ApiException.class);
        PurchaseOrder po = pendingPo();
        assertThatThrownBy(() -> purchase.receive(po.getId(), new PurchaseDtos.ReceiveRequest(warehouse,
            List.of(new PurchaseDtos.ReceiveLine(po.getLines().get(0).getId(), bd("10"), null, null)),
            "BILL-9", null, null, null, null, null, null, null, true, null))).isInstanceOf(ApiException.class);
    }
}
