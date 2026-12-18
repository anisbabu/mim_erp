package com.mim.erp.purchase;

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

/** Editing, cancelling and closing short a purchase order: what has arrived stays fixed. */
@SpringBootTest
@Testcontainers
class PurchaseOrderEditTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired PurchaseService purchase;
    @Autowired JdbcTemplate jdbc;

    private static final LocalDate TODAY = LocalDate.now();
    private UUID supplier, supplier2, warehouse, productA, productB, productC;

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
        supplier = UUID.randomUUID(); supplier2 = UUID.randomUUID();
        jdbc.update("insert into supplier (id, code, name, credit_days) values (?,?,?,30)", supplier, "S" + k, "Test supplier");
        jdbc.update("insert into supplier (id, code, name, credit_days) values (?,?,?,30)", supplier2, "T" + k, "Other supplier");
        warehouse = UUID.randomUUID();
        jdbc.update("insert into warehouse (id, code, name) values (?,?,?)", warehouse, "W" + k, "TEST WH");
        productA = UUID.randomUUID(); productB = UUID.randomUUID(); productC = UUID.randomUUID();
        jdbc.update("insert into product (id, sku, name, type) values (?,?,?, 'HARDWARE')", productA, "A" + k, "Hinge");
        jdbc.update("insert into product (id, sku, name, type) values (?,?,?, 'HARDWARE')", productB, "B" + k, "Handle");
        jdbc.update("insert into product (id, sku, name, type) values (?,?,?, 'HARDWARE')", productC, "C" + k, "Lock");
        UUID user = UUID.randomUUID();
        jdbc.update("insert into app_user (id, username, password_hash, role) values (?,?,?, 'ADMIN')", user, "t" + k, "x");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            new AuthPrincipal(user, "t" + k, "ADMIN", "Test"), null, List.of()));
    }

    @AfterEach
    void clearAuth() { SecurityContextHolder.clearContext(); }

    private static BigDecimal bd(String s) { return new BigDecimal(s); }

    private PurchaseOrder po() {
        return purchase.createPo(new PurchaseDtos.CreatePoRequest(supplier, null, null, List.of(
            new PurchaseDtos.CreatePoLine(productA, bd("10"), bd("100"), false),
            new PurchaseDtos.CreatePoLine(productB, bd("10"), bd("50"), false))));
    }

    private UUID line(UUID poId, UUID product) {
        return purchase.viewDetails(poId).lines().stream().filter(l -> l.productId().equals(product)).findFirst().orElseThrow().poLineId();
    }

    private PurchaseDtos.PoLineView view(UUID poId, UUID product) {
        return purchase.viewDetails(poId).lines().stream().filter(l -> l.productId().equals(product)).findFirst().orElseThrow();
    }

    private void receive(UUID poId, UUID product, String qty) {
        purchase.receive(poId, new PurchaseDtos.ReceiveRequest(warehouse,
            List.of(new PurchaseDtos.ReceiveLine(line(poId, product), bd(qty), null, null)),
            null, null, null, null, null, null, null, null));
    }

    @Test
    void nothingReceivedEverythingCanChange() {
        PurchaseOrder po = po();
        purchase.editPo(po.getId(), new PurchaseDtos.EditPoRequest(supplier2, "MY-PO-1", TODAY.minusDays(2), "fixed", List.of(
            new PurchaseDtos.EditPoLine(line(po.getId(), productA), productC, bd("4"), bd("120"), false)), "wrong order"));
        var d = purchase.viewDetails(po.getId());
        assertThat(d.poNo()).isEqualTo("MY-PO-1");
        assertThat(d.supplierId()).isEqualTo(supplier2);
        assertThat(d.orderDate()).isEqualTo(TODAY.minusDays(2));
        assertThat(d.lines()).singleElement().satisfies(l -> {
            assertThat(l.productId()).isEqualTo(productC);
            assertThat(l.qtyOrdered()).isEqualByComparingTo("4");
            assertThat(l.qtyBalance()).isEqualByComparingTo("4");
            assertThat(l.unitPrice()).isEqualByComparingTo("120");
        });
        assertThat(d.revision()).isEqualTo(1);
        assertThat(d.changeReason()).isEqualTo("wrong order");
        assertThatThrownBy(() -> purchase.editPo(po.getId(), new PurchaseDtos.EditPoRequest(supplier2, null, null, null, List.of(
            new PurchaseDtos.EditPoLine(null, productA, bd("1"), bd("1"), false)), " ")))
            .isInstanceOf(ApiException.class).hasMessageContaining("reason");
    }

    @Test
    void partlyReceivedOnlyTheRestChanges() {
        PurchaseOrder po = po();
        receive(po.getId(), productA, "4");
        UUID a = line(po.getId(), productA), b = line(po.getId(), productB);

        assertThatThrownBy(() -> purchase.editPo(po.getId(), new PurchaseDtos.EditPoRequest(supplier, null, null, null, List.of(
            new PurchaseDtos.EditPoLine(a, productA, bd("3"), bd("100"), false)), "less")))
            .isInstanceOf(ApiException.class).hasMessageContaining("can't be less");
        assertThatThrownBy(() -> purchase.editPo(po.getId(), new PurchaseDtos.EditPoRequest(supplier, null, null, null, List.of(
            new PurchaseDtos.EditPoLine(b, productB, bd("10"), bd("50"), false)), "drop A")))
            .isInstanceOf(ApiException.class).hasMessageContaining("can't be removed");
        assertThatThrownBy(() -> purchase.editPo(po.getId(), new PurchaseDtos.EditPoRequest(supplier2, null, null, null, List.of(
            new PurchaseDtos.EditPoLine(a, productA, bd("10"), bd("100"), false)), "other")))
            .isInstanceOf(ApiException.class).hasMessageContaining("supplier");
        assertThatThrownBy(() -> purchase.cancelPo(po.getId(), "no"))
            .isInstanceOf(ApiException.class).hasMessageContaining("Close the rest");

        // A down to 6 (4 came, 2 to come), B removed, C added
        purchase.editPo(po.getId(), new PurchaseDtos.EditPoRequest(supplier, null, null, null, List.of(
            new PurchaseDtos.EditPoLine(a, productA, bd("6"), bd("110"), false),
            new PurchaseDtos.EditPoLine(null, productC, bd("3"), bd("20"), false)), "supplier short"));
        assertThat(view(po.getId(), productA).qtyBalance()).isEqualByComparingTo("2");
        assertThat(view(po.getId(), productA).qtyReceived()).isEqualByComparingTo("4");
        assertThat(view(po.getId(), productC).qtyBalance()).isEqualByComparingTo("3");
        assertThat(purchase.viewDetails(po.getId()).lines()).hasSize(2);
        // the goods receipt keeps its own price
        assertThat(jdbc.queryForObject("select unit_price from grn_line where po_line_id = ?", BigDecimal.class, a))
            .isEqualByComparingTo("100");

        // the rest will never come
        purchase.closeRest(po.getId(), "supplier stopped this item");
        var d = purchase.viewDetails(po.getId());
        assertThat(d.lines()).allSatisfy(l -> assertThat(l.qtyBalance()).isEqualByComparingTo("0"));
        assertThat(view(po.getId(), productA).qtyClosed()).isEqualByComparingTo("2");
        assertThat(d.progress().get("receiptStatus")).isEqualTo("DONE");
        assertThat(purchase.openOrders()).noneMatch(o -> o.getId().equals(po.getId()));
        assertThatThrownBy(() -> purchase.editPo(po.getId(), new PurchaseDtos.EditPoRequest(supplier, null, null, null, List.of(
            new PurchaseDtos.EditPoLine(a, productA, bd("6"), bd("110"), false)), "again")))
            .isInstanceOf(ApiException.class).hasMessageContaining("purchase return");
    }

    @Test
    void cancelWhenNothingReceived() {
        PurchaseOrder po = po();
        assertThatThrownBy(() -> purchase.closeRest(po.getId(), "x")).isInstanceOf(ApiException.class).hasMessageContaining("cancel it");
        purchase.cancelPo(po.getId(), "ordered by mistake");
        var d = purchase.viewDetails(po.getId());
        assertThat(d.status()).isEqualTo("CANCELLED");
        assertThat(d.changeReason()).isEqualTo("ordered by mistake");
        assertThat(purchase.openOrders()).noneMatch(o -> o.getId().equals(po.getId()));
        assertThatThrownBy(() -> purchase.cancelPo(po.getId(), "again")).isInstanceOf(ApiException.class).hasMessageContaining("cancelled");
        assertThatThrownBy(() -> purchase.receive(po.getId(), new PurchaseDtos.ReceiveRequest(warehouse, List.of(), null, null, null,
            null, null, null, null, null))).isInstanceOf(ApiException.class);
    }
}
