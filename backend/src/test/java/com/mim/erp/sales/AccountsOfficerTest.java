package com.mim.erp.sales;

import com.mim.erp.accounting.ReportService;
import com.mim.erp.auth.AppUser;
import com.mim.erp.auth.AuthPrincipal;
import com.mim.erp.auth.JwtService;
import com.mim.erp.auth.UserService;
import com.mim.erp.common.ApiException;
import com.mim.erp.dashboard.DashboardService;
import com.mim.erp.inventory.InventoryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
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
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** An accounts officer keys in other people's sales and sees only sales, stock, the sales register, the sales ledger, customer invoices and receipts. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class AccountsOfficerTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired com.mim.erp.accounting.LedgerService ledgers;
    @Autowired UserService userService;
    @Autowired SalesService sales;
    @Autowired SalesReturnService returns;
    @Autowired InventoryService inventory;
    @Autowired ReportService reports;
    @Autowired DashboardService dashboard;
    @Autowired JwtService jwt;
    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void clearAuth() { SecurityContextHolder.clearContext(); }

    private UUID shop() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into shop (id, code, name, primary_line) values (?,?,?, 'HARDWARE')", id, "S" + id.toString().substring(0, 6), "Shop");
        return id;
    }

    private AppUser user(String role, UUID shop) {
        return userService.create(role.toLowerCase() + UUID.randomUUID().toString().substring(0, 6), "secret1", role, "01700000000", role, Set.of(shop));
    }

    @Test
    @SuppressWarnings("unchecked")
    void keysInSalesForOthers() {
        UUID shop = shop(), other = shop(), wh = UUID.randomUUID(), product = UUID.randomUUID(), customer = UUID.randomUUID();
        String k = wh.toString().substring(0, 6);
        jdbc.update("insert into warehouse (id, code, name) values (?,?,?)", wh, "W" + k, "WH");
        jdbc.update("insert into product (id, sku, name, type) values (?,?,?, 'HARDWARE')", product, "P" + k, "Hinge");
        jdbc.update("insert into customer (id, code, name, type, credit_days, credit_limit) values (?,?,?, 'PARTY', 0, 100000)", customer, "C" + k, "Cust");
        LocalDate today = LocalDate.now();
        inventory.addLayer(product, wh, null, new BigDecimal("100"), new BigDecimal("10"), today, today, "OPENING", null);
        AppUser seller = user("SALESPERSON", shop), officer = user("ACCOUNTS_OFFICER", shop);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            new AuthPrincipal(officer.getId(), officer.getUsername(), officer.getRole(), "Officer"), null, List.of()));

        sales.createOrder(order(shop, customer, seller.getId(), "CREDIT", product, wh, "3"));
        sales.createOrder(order(shop, customer, seller.getId(), "CASH", product, wh, "2"));
        assertThat(jdbc.queryForObject("select count(*) from sales_order where salesperson_id = ?", Integer.class, seller.getId())).isEqualTo(2);

        assertThatThrownBy(() -> sales.createOrder(order(shop, customer, null, "CASH", product, wh, "1"))).hasMessageContaining("Select a salesperson");
        assertThatThrownBy(() -> sales.createOrder(order(shop, customer, officer.getId(), "CASH", product, wh, "1")))
            .hasMessageContaining("cannot be the salesperson");
        assertThatThrownBy(() -> sales.createOrder(order(other, customer, seller.getId(), "CASH", product, wh, "1"))).isInstanceOf(ApiException.class);

        assertThat((BigDecimal) reports.salesLedger(today, today, "ALL").get("total")).isEqualByComparingTo("500");
        assertThat((BigDecimal) reports.salesLedger(today, today, "CREDIT").get("total")).isEqualByComparingTo("300");
        Map<String, Object> cash = reports.salesLedger(today, today, "CASH");
        assertThat((BigDecimal) cash.get("total")).isEqualByComparingTo("200");
        assertThat(((List<Map<String, Object>>) cash.get("rows")).get(0).get("salesperson")).isEqualTo("SALESPERSON");
        assertThat((List<?>) dashboard.dashboard().get("cards")).hasSize(3);

        // goods come back: on a sale of the officer's own shop only
        UUID soId = jdbc.queryForObject("select id from sales_order where salesperson_id = ? and payment_mode = 'CREDIT'", UUID.class, seller.getId());
        UUID dcLine = jdbc.queryForObject("select dl.id from dc_line dl join delivery_challan dc on dc.id = dl.dc_id where dc.so_id = ?", UUID.class, soId);
        var back = new SalesReturnService.CreateRequest(soId, "damaged", null, List.of(new SalesReturnService.Line(dcLine, new BigDecimal("1"))), null, null);
        assertThat((BigDecimal) returns.create(back).get("goodsValue")).isEqualByComparingTo("100");
        assertThat(inventory.available(product, wh)).isEqualByComparingTo("96");
        AppUser outsider = user("ACCOUNTS_OFFICER", other);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            new AuthPrincipal(outsider.getId(), outsider.getUsername(), outsider.getRole(), "Outsider"), null, List.of()));
        assertThatThrownBy(() -> returns.create(back)).hasMessageContaining("not assigned to");
    }

    private static SalesDtos.CreateOrderRequest order(UUID shop, UUID customer, UUID seller, String pay, UUID product, UUID wh, String qty) {
        return new SalesDtos.CreateOrderRequest(shop, customer, seller, pay,
            List.of(new SalesDtos.Allocation(product, wh, new BigDecimal(qty), new BigDecimal("100"), null, null, null, null, null, null, null, null)),
            null, "x", "x", null, null, null, null, null);
    }

    @Test
    void opensOnlyItsOwnScreens() {
        UUID own = shop();
        String token = jwt.issue(user("ACCOUNTS_OFFICER", own));
        for (String ok : List.of("/api/sales/orders", "/api/sales/challans", "/api/sales/reports/commission?from=2026-01-01&to=2026-01-02",
                "/api/inventory/overview", "/api/inventory/price-variance", "/api/accounting/reports/sales-register",
                "/api/accounting/reports/sales-ledger", "/api/accounting/reports/sales-ledger/pdf", "/api/accounting/reports/sales-ledger/pdf?lang=bn",
                "/api/accounting/customer-invoices/group-outstanding", "/api/dashboard", "/api/accounting/customer-invoices",
                "/api/accounting/payments?direction=IN", "/api/accounting/banks?activeOnly=true", "/api/shop-cash/shops", "/api/shop-cash/expense-ledgers",
                "/api/accounting/reports/cash-book", "/api/accounting/reports/cash-book/pdf", "/api/accounting/reports/cash-book?account=" + ledgers.shopCashLedger(own).getCode()))
            assertThat(status(HttpMethod.GET, ok, token)).as(ok).isEqualTo(200);
        for (String no : List.of("/api/accounting/reports/ledger?accountId=" + UUID.randomUUID(), "/api/accounting/reports/daily-due",
                "/api/accounting/journal", "/api/accounting/cheques", "/api/accounting/reports/party-statement", "/api/purchase/orders",
                "/api/hr/employees", "/api/audit-log"))
            assertThat(status(HttpMethod.GET, no, token)).as(no).isEqualTo(403);
        String otherShop = ledgers.shopCashLedger(shop()).getCode();   // the cash of another shop stays closed
        assertThat(status(HttpMethod.GET, "/api/accounting/reports/cash-book?account=" + otherShop, token)).isEqualTo(422);
        assertThat(status(HttpMethod.GET, "/api/accounting/reports/cash-book/pdf?account=" + otherShop, token)).isEqualTo(422);
        String id = UUID.randomUUID().toString();
        assertThat(status(HttpMethod.POST, "/api/sales/orders/" + id + "/cancel", token)).isNotEqualTo(403);
        assertThat(status(HttpMethod.POST, "/api/sales/orders/" + id + "/close", token)).isNotEqualTo(403);
        assertThat(status(HttpMethod.PUT, "/api/sales/orders/" + id, token)).isNotEqualTo(403);   // may edit a sale
        assertThat(status(HttpMethod.POST, "/api/sales/returns", token)).isNotEqualTo(403);   // may take goods back
        assertThat(status(HttpMethod.GET, "/api/sales/returns", token)).isEqualTo(200);
        assertThat(status(HttpMethod.POST, "/api/gate/x/collect", token)).isEqualTo(403);
        assertThat(status(HttpMethod.POST, "/api/users", token)).isEqualTo(403);
        assertThat(status(HttpMethod.POST, "/api/purchase/direct", token)).isEqualTo(403);
        assertThat(status(HttpMethod.POST, "/api/shop-cash/expense", token)).isEqualTo(422);
        assertThat(status(HttpMethod.POST, "/api/master/suppliers", token, "{\"name\":\"Outside shop\"}")).isEqualTo(200);
        assertThat(status(HttpMethod.POST, "/api/master/warehouses", token)).isEqualTo(403);
        String seller = jwt.issue(user("SALESPERSON", shop()));
        assertThat(status(HttpMethod.GET, "/api/shop-cash/shops", seller)).isEqualTo(403);
    }

    @Test
    void takesCustomerReceiptsButNoSupplierPayments() {
        UUID customer = UUID.randomUUID(), supplier = UUID.randomUUID();
        String k = customer.toString().substring(0, 6);
        jdbc.update("insert into customer (id, code, name, type, credit_days, credit_limit) values (?,?,?, 'PARTY', 0, 100000)", customer, "C" + k, "Cust");
        jdbc.update("insert into supplier (id, code, name) values (?,?,?)", supplier, "V" + k, "Supp");
        String officer = jwt.issue(user("ACCOUNTS_OFFICER", shop())), accountant = jwt.issue(user("ACCOUNTANT", shop()));

        assertThat(status(HttpMethod.POST, "/api/accounting/payments", officer, voucher("IN", "CUSTOMER", customer))).isEqualTo(200);
        assertThat(status(HttpMethod.POST, "/api/accounting/payments", officer, voucher("OUT", "SUPPLIER", supplier))).isEqualTo(422);
        assertThat(status(HttpMethod.POST, "/api/accounting/payments", officer, voucher("IN", "SUPPLIER", supplier))).isEqualTo(422);
        assertThat(jdbc.queryForObject("select count(*) from payment where party_id = ?", Integer.class, supplier)).isZero();
        assertThat(status(HttpMethod.POST, "/api/accounting/payments", accountant, voucher("OUT", "SUPPLIER", supplier))).isEqualTo(200);

        String receipt = "/api/accounting/payments/" + paymentOf(customer), payment = "/api/accounting/payments/" + paymentOf(supplier);
        assertThat(status(HttpMethod.GET, receipt + "/pdf", officer)).isEqualTo(200);
        assertThat(status(HttpMethod.POST, receipt + "/whatsapp", officer)).isEqualTo(200);
        assertThat(status(HttpMethod.GET, payment + "/pdf", accountant)).isEqualTo(200);
        assertThat(status(HttpMethod.GET, "/api/accounting/parties/CUSTOMER/" + customer + "/open-items", officer)).isEqualTo(200);
        for (String no : List.of(payment + "/pdf", payment + "/image", "/api/accounting/payments?direction=OUT",
                "/api/accounting/parties/SUPPLIER/" + supplier + "/open-items"))
            assertThat(status(HttpMethod.GET, no, officer)).as(no).isEqualTo(422);
        assertThat(status(HttpMethod.POST, "/api/accounting/petty-cash", officer)).isEqualTo(403);
    }

    private UUID paymentOf(UUID party) { return jdbc.queryForObject("select id from payment where party_id = ?", UUID.class, party); }

    private static String voucher(String direction, String partyType, UUID party) {
        return "{\"direction\":\"%s\",\"partyType\":\"%s\",\"partyId\":\"%s\",\"amount\":50,\"method\":\"CASH\"}".formatted(direction, partyType, party);
    }

    private int status(HttpMethod m, String path, String token) { return status(m, path, token, "{}"); }

    private int status(HttpMethod m, String path, String token, String body) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(token);
        h.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange(path, m, new HttpEntity<>(m == HttpMethod.GET ? null : body, h), byte[].class).getStatusCode().value();
    }
}
