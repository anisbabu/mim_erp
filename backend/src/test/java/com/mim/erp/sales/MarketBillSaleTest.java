package com.mim.erp.sales;

import com.mim.erp.auth.AuthPrincipal;
import com.mim.erp.inventory.InventoryService;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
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

/** A Market Bill sale counts for the salesperson who owns the ledger and prints the real buyer under it. */
@SpringBootTest
@Testcontainers
class MarketBillSaleTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired SalesService sales;
    @Autowired InventoryService inventory;
    @Autowired JdbcTemplate jdbc;

    private static final LocalDate TODAY = LocalDate.now();
    private UUID shop, warehouse, product, user;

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
        user = UUID.randomUUID();
        jdbc.update("insert into app_user (id, username, password_hash, role) values (?,?,?, 'ADMIN')", user, "t" + k, "x");
        shop = UUID.randomUUID();
        jdbc.update("insert into shop (id, code, name, primary_line) values (?,?,?, 'HARDWARE')", shop, "SH" + k, "Test shop");
        warehouse = UUID.randomUUID();
        jdbc.update("insert into warehouse (id, code, name) values (?,?,?)", warehouse, "W" + k, "TEST WH");
        product = UUID.randomUUID();
        jdbc.update("insert into product (id, sku, name, type) values (?,?,?, 'HARDWARE')", product, "P" + k, "Test hinge");
        inventory.addLayer(product, warehouse, null, new BigDecimal("1000"), new BigDecimal("60"), TODAY, TODAY, "OPENING", null);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            new AuthPrincipal(user, "t" + k, "ADMIN", "Test"), null, List.of()));
    }

    @AfterEach
    void clearAuth() { SecurityContextHolder.clearContext(); }

    private UUID customer(String name, UUID parent, UUID employee) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into customer (id, code, name, type, credit_days, credit_limit, parent_id, salesperson_id) values (?,?,?, 'PARTY', 0, 1000000, ?, ?)",
            id, "C" + id.toString().substring(0, 8), name, parent, employee);
        return id;
    }

    private SalesDtos.OrderResult order(UUID customer, String client) {
        return sales.createOrder(new SalesDtos.CreateOrderRequest(shop, customer, user, "CREDIT",
            List.of(new SalesDtos.Allocation(product, null, new BigDecimal("2"), new BigDecimal("100"), null)),
            null, "test", "test", null, "Cumilla Sador", "01704-029801", null, null, client));
    }

    private UUID sellerOf(UUID soId) {
        return jdbc.queryForObject("select salesperson_id from sales_order where id = ?", UUID.class, soId);
    }

    private String invoice(UUID soId) throws Exception {
        return new PdfTextExtractor(new PdfReader(sales.generateInvoicePdf(soId, false))).getTextFromPage(1);
    }

    @Test
    void marketBillSaleGoesToTheLedgersSalespersonAndPrintsTheClient() throws Exception {
        UUID employee = UUID.randomUUID(), ruhul = UUID.randomUUID();
        String k = employee.toString().substring(0, 8);
        jdbc.update("insert into employee (id, code, name) values (?,?, 'Ruhul Amin')", employee, "E" + k);
        jdbc.update("insert into app_user (id, username, password_hash, role, employee_id) values (?,?, 'x', 'MANAGER', ?)", ruhul, "r" + k, employee);
        UUID group = customer("RUHUL BHAI (MANAGER)", null, employee);   // the salesperson is set on the group only
        UUID market = customer("MARKET BILL (CASH) (RUHUL)", group, null);

        UUID so = order(market, " Eng. Manik Shaheb ").soId();
        assertThat(sellerOf(so)).isEqualTo(ruhul);
        assertThat(jdbc.queryForObject("select client_name from sales_order where id = ?", String.class, so)).isEqualTo("Eng. Manik Shaheb");
        assertThat(invoice(so)).containsSubsequence("Client Name", "MARKET BILL (CASH) (RUHUL)", "Eng. Manik Shaheb", "Mobile: 01704-029801", "Address: Cumilla Sador");
    }

    @Test
    void otherSalesKeepTheChosenSalespersonAndTheNormalHeader() throws Exception {
        UUID plain = order(customer("POPULAR FURNITURE", null, null), null).soId();
        assertThat(sellerOf(plain)).isEqualTo(user);
        assertThat(invoice(plain)).contains("Customer", "Address").doesNotContain("Client Name");

        UUID unowned = order(customer("MARKET BILL (MEGHNA)", null, null), "Karim").soId();   // nobody linked: keep the choice
        assertThat(sellerOf(unowned)).isEqualTo(user);
    }
}
