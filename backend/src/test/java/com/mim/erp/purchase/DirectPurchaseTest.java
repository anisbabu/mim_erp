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

/** Direct purchase: order, receipt, supplier bill and payment in one save. */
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

    private DirectPurchaseService.Request req(String method, String bankAccountNo) {
        return new DirectPurchaseService.Request(supplier, warehouse, TODAY, "MEMO-1", "spot buy", List.of(
            new PurchaseDtos.CreatePoLine(product, bd("10"), bd("100"), false),
            new PurchaseDtos.CreatePoLine(product, bd("2"), null, true)),
            method, null, bankAccountNo, null, null);
    }

    private BigDecimal owed() {
        return jdbc.queryForObject("""
            select coalesce(sum(jl.credit - jl.debit), 0) from journal_line jl join account a on a.id = jl.account_id
            where a.party_type = 'SUPPLIER' and a.party_id = ?
        """, BigDecimal.class, supplier);
    }

    /** Debit less credit on one ledger, from the entry of this source document. */
    private BigDecimal moved(String code, Object sourceId) {
        return jdbc.queryForObject("""
            select coalesce(sum(jl.debit - jl.credit), 0) from journal_line jl join account a on a.id = jl.account_id
            join journal_entry je on je.id = jl.journal_id where a.code = ? and je.source_id = ?
        """, BigDecimal.class, code, sourceId);
    }

    private BigDecimal stock() {
        return jdbc.queryForObject("select coalesce(sum(qty_received), 0) from grn_line where received_product_id = ?", BigDecimal.class, product);
    }

    private void assertPaidAndClosed(Map<String, Object> r) {
        Map<String, Object> p = poStatus.progress(List.of((UUID) r.get("poId"))).get((UUID) r.get("poId"));
        assertThat(p.get("receiptStatus")).isEqualTo("DONE");
        assertThat(p.get("payStatus")).isEqualTo("PAID");
        assertThat(p.get("status")).isEqualTo("CLOSED");
    }

    @Test
    void stockBillAndCashPaymentInOneSave() {
        Map<String, Object> r = direct.create(req("CASH", null));
        assertThat((String) r.get("poNo")).startsWith("DP-");
        assertThat((String) r.get("voucherNo")).startsWith("PV-");
        assertThat((BigDecimal) r.get("total")).isEqualByComparingTo("1000");
        assertThat(stock()).isEqualByComparingTo("12");
        assertThat(owed()).isEqualByComparingTo("0");
        assertThat(moved("1000", r.get("paymentId"))).isEqualByComparingTo("-1000");
        assertPaidAndClosed(r);
    }

    @Test
    void anOlderUnpaidBillStaysUnpaid() {
        PurchaseOrder old = purchase.createPo(new PurchaseDtos.CreatePoRequest(supplier, null, null, List.of(
            new PurchaseDtos.CreatePoLine(product, bd("1"), bd("300"), false))));
        purchase.receive(old.getId(), new PurchaseDtos.ReceiveRequest(warehouse,
            List.of(new PurchaseDtos.ReceiveLine(old.getLines().get(0).getId(), bd("1"), null, null)),
            "OLD-1", TODAY, null, null, null, null, null, null));

        assertPaidAndClosed(direct.create(req("CASH", null)));
        assertThat(owed()).isEqualByComparingTo("300");
        assertThat(poStatus.progress(List.of(old.getId())).get(old.getId()).get("payStatus")).isEqualTo("UNPAID");
    }

    @Test
    void anOlderAdvanceIsLeftAsItWas() {
        cash.voucher(new CashService.VoucherRequest("OUT", "SUPPLIER", supplier, TODAY, bd("250"), null, "CASH",
            null, null, null, null, null, null, null, null));
        assertPaidAndClosed(direct.create(req("CASH", null)));
        assertThat(owed()).isEqualByComparingTo("-250");
    }

    @Test
    void nothingIsSavedWhenThePaymentFails() {
        assertThatThrownBy(() -> direct.create(req("BANK", " ")))
            .isInstanceOf(ApiException.class).hasMessageContaining("Bank account number");
        assertThat(stock()).isEqualByComparingTo("0");
        assertThat(owed()).isEqualByComparingTo("0");
        assertThat(jdbc.queryForObject("select count(*) from purchase_order where supplier_id = ?", Integer.class, supplier)).isZero();
    }
}
