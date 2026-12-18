package com.mim.erp.dashboard;

import com.mim.erp.auth.AuthPrincipal;
import com.mim.erp.inventory.InventoryService;
import com.mim.erp.sales.SalesDtos;
import com.mim.erp.sales.SalesService;
import org.junit.jupiter.api.AfterEach;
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

/** Every role's home screen loads, and counts what it should. */
@SpringBootTest
@Testcontainers
class DashboardTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired DashboardService dashboard;
    @Autowired SalesService sales;
    @Autowired InventoryService inventory;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void clearAuth() { SecurityContextHolder.clearContext(); }

    private UUID user(String role, UUID shop) {
        UUID id = UUID.randomUUID();
        String name = role.toLowerCase() + id.toString().substring(0, 6);
        jdbc.update("insert into app_user (id, username, password_hash, role) values (?,?,?,?)", id, name, "x", role);
        if (shop != null) jdbc.update("insert into user_shop (user_id, shop_id) values (?,?)", id, shop);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            new AuthPrincipal(id, name, role, "Test"), null, List.of()));
        return id;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> card(Map<String, Object> d, String key) {
        return ((List<Map<String, Object>>) d.get("cards")).stream().filter(c -> key.equals(c.get("key"))).findFirst().orElseThrow();
    }

    @Test
    void everyRoleLoads() {
        LocalDate today = LocalDate.now();
        Integer fy = jdbc.queryForObject("select count(*) from financial_year where is_current and ?::date between start_date and end_date", Integer.class, today.toString());
        if (fy == null || fy == 0) {
            int y = today.getMonthValue() >= 7 ? today.getYear() : today.getYear() - 1;
            jdbc.update("update financial_year set is_current = false");
            jdbc.update("insert into financial_year (name, start_date, end_date, is_current) values (?,?,?,true) on conflict (name) do update set is_current = true",
                y + "-" + (y + 1), LocalDate.of(y, 7, 1), LocalDate.of(y + 1, 6, 30));
        }
        UUID shop = UUID.randomUUID(), wh = UUID.randomUUID(), product = UUID.randomUUID(), customer = UUID.randomUUID();
        String k = shop.toString().substring(0, 6);
        jdbc.update("insert into shop (id, code, name, primary_line) values (?,?,?, 'HARDWARE')", shop, "S" + k, "Shop");
        jdbc.update("insert into warehouse (id, code, name) values (?,?,?)", wh, "W" + k, "WH");
        jdbc.update("insert into product (id, sku, name, type) values (?,?,?, 'HARDWARE')", product, "P" + k, "Hinge");
        jdbc.update("insert into customer (id, code, name, type, credit_days, credit_limit) values (?,?,?, 'PARTY', 0, 1000)", customer, "C" + k, "Cust");
        inventory.addLayer(product, wh, null, new BigDecimal("100"), new BigDecimal("10"), today, today, "OPENING", null);

        UUID seller = user("ADMIN", shop);
        sales.createOrder(new SalesDtos.CreateOrderRequest(shop, customer, seller, "CREDIT",
            List.of(new SalesDtos.Allocation(product, wh, new BigDecimal("9"), new BigDecimal("100"), null, new BigDecimal("5"), null, null, null, null, null, null)),
            null, "x", "x", null, null, null, null, null));

        Map<String, Object> admin = dashboard.dashboard();
        assertThat((BigDecimal) card(admin, "salesToday").get("value")).isEqualByComparingTo("900");
        assertThat((BigDecimal) card(admin, "customersOwe").get("value")).isGreaterThanOrEqualTo(new BigDecimal("500"));
        assertThat(admin.get("chart")).isNotNull();

        user("INVENTORY", null);
        Map<String, Object> w = dashboard.dashboard();
        assertThat(((Number) card(w, "toLoad").get("value")).intValue()).isGreaterThanOrEqualTo(1);
        assertThat(((Number) card(w, "waitingStock").get("value")).intValue()).isGreaterThanOrEqualTo(1);
        dashboard.setMyWarehouse(wh);
        assertThat(dashboard.dashboard().get("warehouseId")).isEqualTo(wh);

        for (String role : List.of("SALESPERSON", "ACCOUNTANT", "MANAGER")) {
            user(role, shop);
            assertThat((List<?>) dashboard.dashboard().get("cards")).isNotEmpty();
        }
    }
}
