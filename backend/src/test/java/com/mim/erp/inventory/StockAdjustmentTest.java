package com.mim.erp.inventory;

import com.mim.erp.auth.AuthPrincipal;
import com.mim.erp.common.ApiException;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A count corrects stock both ways, and the Inventory / Inventory Loss ledgers move with it. */
@SpringBootTest
@Testcontainers
class StockAdjustmentTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired StockAdjustmentService adjustments;
    @Autowired InventoryService inventory;
    @Autowired JdbcTemplate jdbc;

    private static final LocalDate TODAY = LocalDate.now();
    private UUID warehouse, other, product;

    @BeforeEach
    void setUp() {
        int y = TODAY.getMonthValue() >= 7 ? TODAY.getYear() : TODAY.getYear() - 1;
        jdbc.update("update financial_year set is_current = false");
        jdbc.update("insert into financial_year (name, start_date, end_date, is_current) values (?,?,?,true) "
            + "on conflict (name) do update set is_current = true", y + "-" + (y + 1), LocalDate.of(y, 7, 1), LocalDate.of(y + 1, 6, 30));
        String k = UUID.randomUUID().toString().substring(0, 8);
        UUID user = UUID.randomUUID();
        jdbc.update("insert into app_user (id, username, password_hash, role) values (?,?,?, 'ADMIN')", user, "t" + k, "x");
        warehouse = UUID.randomUUID();
        jdbc.update("insert into warehouse (id, code, name) values (?,?,?)", warehouse, "W" + k, "TEST WH");
        other = UUID.randomUUID();
        jdbc.update("insert into warehouse (id, code, name) values (?,?,?)", other, "X" + k, "OTHER WH");
        product = UUID.randomUUID();
        jdbc.update("insert into product (id, sku, name, type) values (?,?,?, 'HARDWARE')", product, "P" + k, "Test hinge");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            new AuthPrincipal(user, "t" + k, "ADMIN", "Test"), null, List.of()));
    }

    @AfterEach
    void clearAuth() { SecurityContextHolder.clearContext(); }

    private static BigDecimal bd(String s) { return new BigDecimal(s); }

    private void stock(String qty, String cost) {
        inventory.addLayer(product, warehouse, null, bd(qty), bd(cost), TODAY, TODAY, "OPENING", null);
    }

    /** Debit minus credit posted to an account by one adjustment. */
    private BigDecimal posted(UUID adjId, String account) {
        return jdbc.queryForObject("select coalesce(sum(l.debit - l.credit),0) from journal_line l join journal_entry e on e.id = l.journal_id "
            + "join account a on a.id = l.account_id where e.source_type = 'ADJUSTMENT' and e.source_id = ? and a.code = ?",
            BigDecimal.class, adjId, account);
    }

    @Test
    void countAddsStockAtLastCost() {
        stock("100", "60");
        var a = adjustments.adjust("COUNT", product, null, warehouse, bd("10"), "found more", null);
        assertThat(inventory.available(product, warehouse)).isEqualByComparingTo("110");
        assertThat(posted(a.getId(), "1200")).isEqualByComparingTo("600");
        assertThat(posted(a.getId(), "5100")).isEqualByComparingTo("-600");
        assertThat(jdbc.queryForObject("select qty from stock_movement where ref_id = ? and type = 'COUNT'", BigDecimal.class, a.getId()))
            .isEqualByComparingTo("10");
    }

    @Test
    void countStillReducesStock() {
        stock("100", "60");
        var a = adjustments.adjust("COUNT", product, warehouse, null, bd("10"), "found less", null);
        assertThat(inventory.available(product, warehouse)).isEqualByComparingTo("90");
        assertThat(posted(a.getId(), "1200")).isEqualByComparingTo("-600");
        assertThat(posted(a.getId(), "5100")).isEqualByComparingTo("600");
    }

    @Test
    void addingBackAReductionClearsTheLoss() {
        stock("100", "60");
        var less = adjustments.adjust("COUNT", product, warehouse, null, bd("100"), null, null);   // sold-out layer still gives the cost
        var more = adjustments.adjust("COUNT", product, null, warehouse, bd("100"), null, null);
        assertThat(inventory.available(product, warehouse)).isEqualByComparingTo("100");
        assertThat(posted(less.getId(), "5100").add(posted(more.getId(), "5100"))).isEqualByComparingTo("0");
    }

    @Test
    void costCanBeGivenOrTakenFromAnotherWarehouse() {
        stock("5", "60");
        var a = adjustments.adjust("COUNT", product, null, other, bd("2"), null, null);
        assertThat(posted(a.getId(), "1200")).isEqualByComparingTo("120");
        var b = adjustments.adjust("COUNT", product, null, other, bd("2"), null, bd("75.5"));
        assertThat(posted(b.getId(), "1200")).isEqualByComparingTo("151");
    }

    @Test
    void refusesUnknownCostAndTwoWarehouses() {
        assertThatThrownBy(() -> adjustments.adjust("COUNT", product, null, warehouse, bd("10"), null, null))
            .isInstanceOf(ApiException.class).hasMessageContaining("unit cost");
        assertThat(inventory.available(product, warehouse)).isEqualByComparingTo("0");
        assertThatThrownBy(() -> adjustments.adjust("COUNT", product, warehouse, other, bd("10"), null, bd("5")))
            .isInstanceOf(ApiException.class);
    }
}
