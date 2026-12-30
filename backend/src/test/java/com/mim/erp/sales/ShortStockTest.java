package com.mim.erp.sales;

import com.mim.erp.auth.AuthPrincipal;
import com.mim.erp.inventory.InventoryService;
import org.junit.jupiter.api.*;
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

/** A sale with too little stock is still taken: what is there goes out, the rest waits and shows on the report. */
@SpringBootTest
@Testcontainers
class ShortStockTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired SalesService sales;
    @Autowired InventoryService inventory;
    @Autowired ShortStockController report;
    @Autowired JdbcTemplate jdbc;

    private static final LocalDate TODAY = LocalDate.now();
    private UUID shop, warehouse, product, user, customer;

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
        user = UUID.randomUUID(); shop = UUID.randomUUID(); warehouse = UUID.randomUUID(); product = UUID.randomUUID(); customer = UUID.randomUUID();
        jdbc.update("insert into app_user (id, username, password_hash, role) values (?,?,?, 'ADMIN')", user, "t" + k, "x");
        jdbc.update("insert into shop (id, code, name, primary_line) values (?,?,?, 'HARDWARE')", shop, "SH" + k, "Test shop");
        jdbc.update("insert into warehouse (id, code, name) values (?,?,?)", warehouse, "W" + k, "TEST WH");
        jdbc.update("insert into product (id, sku, name, type) values (?,?,?, 'HARDWARE')", product, "P" + k, "Test hinge");
        jdbc.update("insert into customer (id, code, name, type, credit_days, credit_limit) values (?,?,?, 'PARTY', 0, 1000000)",
            customer, "C" + k, "Test customer");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            new AuthPrincipal(user, "t" + k, "ADMIN", "Test"), null, List.of()));
    }

    @AfterEach
    void clearAuth() { SecurityContextHolder.clearContext(); }

    private void stock(String qty) {
        inventory.addLayer(product, warehouse, null, new BigDecimal(qty), new BigDecimal("60"), TODAY, TODAY, "OPENING", null);
    }

    /** What the Token page sends: warehouse and take-now for the part in stock; no warehouse when nothing is. */
    private SalesDtos.OrderResult sell(String qty, String now) {
        BigDecimal n = new BigDecimal(now);
        return sales.createOrder(new SalesDtos.CreateOrderRequest(shop, customer, user, "CREDIT",
            List.of(new SalesDtos.Allocation(product, n.signum() > 0 ? warehouse : null, new BigDecimal(qty), new BigDecimal("100"), null, n)),
            null, "(not authorised)", null, null, null, null, null, null));
    }

    private List<Map<String, Object>> rows() { return of("lines"); }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> of(String part) {
        return ((List<Map<String, Object>>) report.report().get(part)).stream().filter(r -> product.equals(r.get("productId"))).toList();
    }

    private static void qty(Map<String, Object> row, String key, String expected) {
        assertThat((BigDecimal) row.get(key)).as(key).isEqualByComparingTo(expected);
    }

    @Test
    void partInStockGoesOutAndTheRestIsReported() {
        stock("7");
        SalesDtos.OrderResult r = sell("12", "7");

        assertThat(r.totalValue()).isEqualByComparingTo("1200");   // invoice is for the full quantity
        assertThat(r.challanIds()).hasSize(1);
        assertThat(sales.generateInvoicePdf(r.soId(), false)).startsWith("%PDF".getBytes());
        assertThat(inventory.available(product, warehouse)).isEqualByComparingTo("0");
        assertThat(rows()).hasSize(1);
        Map<String, Object> row = rows().get(0);
        assertThat(row.get("soNo")).isEqualTo(r.soNo());
        qty(row, "ordered", "12"); qty(row, "delivered", "7"); qty(row, "pending", "5"); qty(row, "onHand", "0"); qty(row, "short", "5");

        // goods arrive: the line leaves the report and can be delivered
        stock("5");
        assertThat(rows()).isEmpty();
        UUID line = sales.orderLines(r.soId()).get(0).id();
        sales.fulfillOrder(r.soId(), new SalesDtos.FulfillRequest(List.of(new SalesDtos.FulfillLine(line, warehouse, new BigDecimal("5")))));
        assertThat(rows()).isEmpty();
        assertThat(jdbc.queryForObject("select sum(debit) - sum(credit) from journal_line", BigDecimal.class)).isEqualByComparingTo("0");
    }

    @Test
    void nothingInStockIsStillSold() {
        SalesDtos.OrderResult r = sell("5", "0");
        assertThat(r.challanIds()).isEmpty();
        assertThat(sales.generateInvoicePdf(r.soId(), true)).startsWith("%PDF".getBytes());
        assertThat(rows()).hasSize(1);
        qty(rows().get(0), "short", "5");
        sales.cancelOrder(r.soId(), "test");
        assertThat(rows()).isEmpty();
    }

    @Test
    void stockCountsForTheOldestOrderFirst() {
        stock("10");
        SalesDtos.OrderResult first = sell("8", "0"), second = sell("6", "0");
        assertThat(rows()).hasSize(1);   // the first order is covered
        assertThat(rows().get(0).get("soNo")).isEqualTo(second.soNo()).isNotEqualTo(first.soNo());
        qty(rows().get(0), "short", "4");
    }

    @Test
    void productTotalsTellWhatToBuy() {
        UUID supplier = UUID.randomUUID(), po = UUID.randomUUID();
        String k = supplier.toString().substring(0, 8);
        jdbc.update("insert into supplier (id, code, name, mobile) values (?,?,?,?)", supplier, "S" + k, "Test supplier", "01700000000");
        jdbc.update("update product set supplier_id = ? where id = ?", supplier, product);
        jdbc.update("insert into purchase_order (id, po_no, supplier_id, order_date, status) values (?,?,?,?, 'OPEN')", po, "PO" + k, supplier, java.sql.Date.valueOf(TODAY));
        jdbc.update("insert into po_line (po_id, product_id, qty_ordered, qty_balance, unit_price, line_no) values (?,?,3,3,50,1)", po, product);
        sell("5", "0"); sell("6", "0");

        assertThat(of("products")).hasSize(1);
        Map<String, Object> p = of("products").get(0);
        qty(p, "short", "11"); qty(p, "onOrder", "3"); qty(p, "toOrder", "8"); qty(p, "value", "1100");
        assertThat(p.get("orders")).isEqualTo(2);
        assertThat(p.get("supplierMobile")).isEqualTo("01700000000");
        assertThat(report.pdf("en").getBody()).startsWith("%PDF".getBytes());
        assertThat(report.pdf("bn").getBody()).startsWith("%PDF".getBytes());
    }
}
