package com.mim.erp.purchase;

import com.mim.erp.accounting.CashService;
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
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Direct purchase: order, receipt and supplier bill in one save; the bill stays owed until it is paid. */
@SpringBootTest
@Testcontainers
class DirectPurchaseTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired DirectPurchaseService direct;
    @Autowired PurchaseService purchase;
    @Autowired PoStatusService poStatus;
    @Autowired CashService cash;
    @Autowired JdbcTemplate jdbc;

    private static final LocalDate TODAY = LocalDate.now();
    private UUID supplier, warehouse, product;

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
        jdbc.update("insert into supplier (id, code, name, credit_days) values (?,?,?,15)", supplier, "S" + k, "Bill supplier");
        warehouse = UUID.randomUUID();
        jdbc.update("insert into warehouse (id, code, name) values (?,?,?)", warehouse, "W" + k, "TEST WH");
        product = UUID.randomUUID();
        jdbc.update("insert into product (id, sku, name, type) values (?,?,?, 'HARDWARE')", product, "P" + k, "Board");
        UUID user = UUID.randomUUID();
        jdbc.update("insert into app_user (id, username, password_hash, role) values (?,?,?, 'ADMIN')", user, "t" + k, "x");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            new AuthPrincipal(user, "t" + k, "ADMIN", "Test"), null, List.of()));
    }

    @AfterEach
    void clearAuth() { SecurityContextHolder.clearContext(); }

    private static BigDecimal bd(String s) { return new BigDecimal(s); }

    private DirectPurchaseService.Request req(UUID wh) {
        return new DirectPurchaseService.Request(supplier, wh, TODAY, "MEMO-1", List.of(
            new PurchaseDtos.CreatePoLine(product, bd("10"), bd("100"), false),
            new PurchaseDtos.CreatePoLine(product, bd("2"), null, true)));
    }

    private BigDecimal owed() {
        return jdbc.queryForObject("""
            select coalesce(sum(jl.credit - jl.debit), 0) from journal_line jl join account a on a.id = jl.account_id
            where a.party_type = 'SUPPLIER' and a.party_id = ?
        """, BigDecimal.class, supplier);
    }

    private BigDecimal stock() {
        return jdbc.queryForObject("select coalesce(sum(qty_received), 0) from grn_line where received_product_id = ?", BigDecimal.class, product);
    }

    private Map<String, Object> progress(Map<String, Object> r) {
        return poStatus.progress(List.of((UUID) r.get("poId"))).get((UUID) r.get("poId"));
    }

    private void pay(String amount) {
        cash.voucher(new CashService.VoucherRequest("OUT", "SUPPLIER", supplier, TODAY, bd(amount), null, "CASH",
            null, null, null, null, null, null, null, null));
    }

    @Test
    void stockAndBillInOneSaveThenPaidLater() {
        BigDecimal cashBefore = cashBalance();
        Map<String, Object> r = direct.create(req(warehouse));
        assertThat((String) r.get("poNo")).matches("PI#\\d{6}");
        assertThat((String) r.get("grnNo")).matches("GRN-\\d{5}");
        assertThat((String) r.get("billNo")).matches("SB-\\d{6}");
        assertThat(jdbc.queryForList("select entry_no from journal_entry where source_id in (select id from goods_receipt where po_id = ?)",
            String.class, r.get("poId"))).isNotEmpty().allMatch(n -> n.matches("JE-\\d{6}"));
        assertThat((BigDecimal) r.get("total")).isEqualByComparingTo("1000");
        assertThat(r.get("dueDate")).isEqualTo(TODAY.plusDays(15).toString());   // the supplier's credit days
        assertThat(stock()).isEqualByComparingTo("12");
        assertThat(owed()).isEqualByComparingTo("1000");
        assertThat(cashBalance()).isEqualByComparingTo(cashBefore);
        assertThat(jdbc.queryForObject("select count(*) from payment where party_id = ?", Integer.class, supplier)).isZero();
        assertThat(progress(r).get("receiptStatus")).isEqualTo("DONE");
        assertThat(progress(r).get("payStatus")).isEqualTo("UNPAID");

        pay("1000");
        assertThat(owed()).isEqualByComparingTo("0");
        assertThat(progress(r).get("payStatus")).isEqualTo("PAID");
        assertThat(progress(r).get("status")).isEqualTo("CLOSED");
    }

    @Test
    void nothingIsSavedWhenTheReceiptFails() {
        assertThatThrownBy(() -> direct.create(req(null)))
            .isInstanceOf(ApiException.class).hasMessageContaining("warehouse");
        assertThat(stock()).isEqualByComparingTo("0");
        assertThat(owed()).isEqualByComparingTo("0");
        assertThat(jdbc.queryForObject("select count(*) from purchase_order where supplier_id = ?", Integer.class, supplier)).isZero();
    }

    private BigDecimal cashBalance() {
        return jdbc.queryForObject("select coalesce(sum(jl.debit - jl.credit), 0) from journal_line jl "
            + "join account a on a.id = jl.account_id where a.code = '1000'", BigDecimal.class);
    }
}
