package com.mim.erp.sales;

import com.mim.erp.accounting.LedgerService;
import com.mim.erp.auth.AuthPrincipal;
import com.mim.erp.common.ApiException;
import com.mim.erp.inventory.InventoryService;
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

/** Editing, cancelling and closing short a sale: what has been delivered stays fixed, the books stay right. */
@SpringBootTest
@Testcontainers
class SalesOrderEditTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired SalesService sales;
    @Autowired InventoryService inventory;
    @Autowired LedgerService ledgers;
    @Autowired JdbcTemplate jdbc;

    private static final LocalDate TODAY = LocalDate.now();
    private UUID shop, warehouse, product, product2, user;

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
        product = UUID.randomUUID(); product2 = UUID.randomUUID();
        jdbc.update("insert into product (id, sku, name, type) values (?,?,?, 'HARDWARE')", product, "P" + k, "Test hinge");
        jdbc.update("insert into product (id, sku, name, type) values (?,?,?, 'HARDWARE')", product2, "Q" + k, "Test handle");
        inventory.addLayer(product, warehouse, null, new BigDecimal("1000"), new BigDecimal("60"), TODAY, TODAY, "OPENING", null);
        inventory.addLayer(product2, warehouse, null, new BigDecimal("1000"), new BigDecimal("20"), TODAY, TODAY, "OPENING", null);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            new AuthPrincipal(user, "t" + k, "ADMIN", "Test"), null, List.of()));
    }

    @AfterEach
    void clearAuth() { SecurityContextHolder.clearContext(); }

    private UUID customer() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into customer (id, code, name, type, credit_days, credit_limit) values (?,?,?, 'PARTY', 0, 1000000)",
            id, "C" + id.toString().substring(0, 8), "Test customer");
        return id;
    }

    private static BigDecimal bd(String s) { return new BigDecimal(s); }

    /** qty ordered, of which take-now delivered today. */
    private SalesDtos.Allocation line(UUID p, String qty, String price, String takeNow) {
        return new SalesDtos.Allocation(p, warehouse, bd(qty), bd(price), null, bd(takeNow), null, null, null, null, null, null);
    }

    private SalesDtos.OrderResult order(UUID customer, String mode, String transport, SalesDtos.Allocation... a) {
        return sales.createOrder(new SalesDtos.CreateOrderRequest(shop, customer, user, mode, List.of(a),
            null, "test", "test", transport == null ? null : bd(transport), null, null, null, null));
    }

    private BigDecimal balance(UUID customer) {
        return jdbc.queryForObject("""
            select coalesce(sum(jl.debit - jl.credit), 0) from journal_line jl join account a on a.id = jl.account_id
            where a.party_type = 'CUSTOMER' and a.party_id = ?
        """, BigDecimal.class, customer);
    }

    private BigDecimal ledger(String code) {
        return jdbc.queryForObject("select coalesce(sum(jl.credit - jl.debit), 0) from journal_line jl join account a on a.id = jl.account_id where a.code = ?",
            BigDecimal.class, code);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> lines(UUID soId) { return (List<Map<String, Object>>) sales.editView(soId).get("lines"); }

    private UUID lineOf(UUID soId, UUID p) {
        return lines(soId).stream().filter(l -> l.get("productId").equals(p)).map(l -> (UUID) l.get("id")).findFirst().orElseThrow();
    }

    private static String pdfText(byte[] pdf) {
        try { return new com.lowagie.text.pdf.parser.PdfTextExtractor(new com.lowagie.text.pdf.PdfReader(pdf)).getTextFromPage(1); }
        catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    private String status(UUID soId) { return jdbc.queryForObject("select status from sales_order where id = ?", String.class, soId); }

    private void fulfilAll(UUID soId) {
        var fl = lines(soId).stream().filter(l -> ((BigDecimal) l.get("qtyPending")).signum() > 0)
            .map(l -> new SalesDtos.FulfillLine((UUID) l.get("id"), warehouse, (BigDecimal) l.get("qtyPending"))).toList();
        sales.fulfillOrder(soId, new SalesDtos.FulfillRequest(fl));
    }

    /** Credit sale, nothing delivered: change everything, move to another customer; delivery then books the new figures. */
    @Test
    void nothingDeliveredEverythingChanges() {
        UUID c1 = customer(), c2 = customer();
        var so = order(c1, "CREDIT", "50", line(product, "5", "100", "0"));
        assertThat(balance(c1)).isEqualByComparingTo("50");   // transport is booked at once

        sales.editOrder(so.soId(), new SalesDtos.EditOrderRequest(c2, List.of(
            new SalesDtos.EditLine(lineOf(so.soId(), product), product, bd("3"), bd("120"), bd("10")),
            new SalesDtos.EditLine(null, product2, bd("2"), bd("40"), null)), bd("80"), null, "customer asked", null, null));
        assertThat(balance(c1)).isEqualByComparingTo("0");
        assertThat(balance(c2)).isEqualByComparingTo("80");
        var v = sales.editView(so.soId());
        assertThat(v.get("revision")).isEqualTo(1);
        assertThat(v.get("changeReason")).isEqualTo("customer asked");
        assertThat(status(so.soId())).isEqualTo("PENDING");
        assertThat(pdfText(sales.generateInvoicePdf(so.soId(), false))).contains("REVISED");

        fulfilAll(so.soId());
        // 3 x 120 - 10 + 2 x 40 + 80 transport
        assertThat(balance(c2)).isEqualByComparingTo("510");
        assertThat(status(so.soId())).isEqualTo("DELIVERED");
        assertThat(ledgers.revenueBooked("SALES_DELIVERY", List.of(so.soId()))).isEqualByComparingTo("510");
        assertThat(jdbc.queryForObject("select count(*) from customer_invoice where customer_id = ?", Integer.class, c1)).isZero();
        assertThatThrownBy(() -> sales.editOrder(so.soId(), new SalesDtos.EditOrderRequest(null, List.of(
            new SalesDtos.EditLine(lineOf(so.soId(), product), product, bd("3"), bd("120"), null)), null, null, "again", null, null)))
            .isInstanceOf(ApiException.class).hasMessageContaining("sales return");
        assertThatThrownBy(() -> sales.editOrder(so.soId(), new SalesDtos.EditOrderRequest(null, List.of(), null, null, " ", null, null)))
            .isInstanceOf(ApiException.class);
    }

    /** Partly delivered: the delivered part is fixed, the rest changes; closing the rest leaves only what went out. */
    @Test
    void partlyDeliveredOnlyTheRestChanges() {
        UUID c = customer(), other = customer();
        var so = order(c, "CREDIT", null, line(product, "10", "100", "4"), line(product2, "5", "40", "0"));
        UUID a = lineOf(so.soId(), product), b = lineOf(so.soId(), product2);
        assertThat(balance(c)).isEqualByComparingTo("400");

        assertThatThrownBy(() -> sales.editOrder(so.soId(), new SalesDtos.EditOrderRequest(null, List.of(
            new SalesDtos.EditLine(a, product, bd("3"), bd("100"), null)), null, null, "less", null, null)))
            .isInstanceOf(ApiException.class).hasMessageContaining("can't be less");
        assertThatThrownBy(() -> sales.editOrder(so.soId(), new SalesDtos.EditOrderRequest(null, List.of(
            new SalesDtos.EditLine(a, product, bd("10"), bd("90"), null)), null, null, "price", null, null)))
            .isInstanceOf(ApiException.class).hasMessageContaining("price can't change");
        assertThatThrownBy(() -> sales.editOrder(so.soId(), new SalesDtos.EditOrderRequest(null, List.of(
            new SalesDtos.EditLine(b, product2, bd("5"), bd("40"), null)), null, null, "drop", null, null)))
            .isInstanceOf(ApiException.class).hasMessageContaining("can't be removed");
        assertThatThrownBy(() -> sales.editOrder(so.soId(), new SalesDtos.EditOrderRequest(other, List.of(
            new SalesDtos.EditLine(a, product, bd("10"), bd("100"), null), new SalesDtos.EditLine(b, product2, bd("5"), bd("40"), null)),
            null, null, "who", null, null))).isInstanceOf(ApiException.class).hasMessageContaining("customer can't change");
        assertThatThrownBy(() -> sales.cancelOrder(so.soId(), "no")).isInstanceOf(ApiException.class).hasMessageContaining("Close the rest");

        // A: 6 (4 went, 2 to go); B: 2 at 45; transport added later
        sales.editOrder(so.soId(), new SalesDtos.EditOrderRequest(null, List.of(
            new SalesDtos.EditLine(a, product, bd("6"), bd("100"), null),
            new SalesDtos.EditLine(b, product2, bd("2"), bd("45"), null)), bd("30"), bd("10"), "short stock", null, null));
        assertThat(balance(c)).isEqualByComparingTo("430");
        assertThat(lines(so.soId())).filteredOn(l -> l.get("id").equals(a)).singleElement()
            .satisfies(l -> assertThat((BigDecimal) l.get("qtyPending")).isEqualByComparingTo("2"));

        sales.closeRest(so.soId(), "customer took no more");
        assertThat(lines(so.soId())).singleElement().satisfies(l -> {
            assertThat((BigDecimal) l.get("qty")).isEqualByComparingTo("4");
            assertThat((BigDecimal) l.get("qtyPending")).isEqualByComparingTo("0");
        });
        assertThat(status(so.soId())).isIn("DELIVERED", "CLOSED");
        assertThat(balance(c)).isEqualByComparingTo("430");   // 4 x 100 + 30 transport
        assertThat(jdbc.queryForObject("select count(*) from so_progress where so_id = ? and delivery_status = 'DONE'", Integer.class, so.soId())).isOne();
    }

    /** Cash sale cancelled before delivery: the money goes back, nothing stays on the customer's account. */
    @Test
    void cancelReversesTheSale() {
        UUID c = customer();
        BigDecimal cashBefore = ledger("1000").negate(), transportBefore = ledger("4400");
        var so = order(c, "CASH", "50", line(product, "5", "100", "0"));
        assertThat(balance(c)).isEqualByComparingTo("-500");   // advance for the goods still to go
        assertThatThrownBy(() -> sales.closeRest(so.soId(), "x")).isInstanceOf(ApiException.class).hasMessageContaining("cancel it");

        sales.cancelOrder(so.soId(), "customer changed mind");
        assertThat(status(so.soId())).isEqualTo("CANCELLED");
        assertThat(balance(c)).isEqualByComparingTo("0");
        assertThat(ledger("4400")).isEqualByComparingTo(transportBefore);
        assertThat(ledger("1000").negate()).isEqualByComparingTo(cashBefore);
        assertThat(jdbc.queryForObject("select count(*) from customer_invoice where so_id = ?", Integer.class, so.soId())).isZero();
        assertThatThrownBy(() -> sales.fulfillOrder(so.soId(), new SalesDtos.FulfillRequest(List.of(
            new SalesDtos.FulfillLine(lineOf(so.soId(), product), warehouse, bd("1")))))).isInstanceOf(ApiException.class).hasMessageContaining("cancelled");
        assertThat(sales.generateInvoicePdf(so.soId(), false)).isNotEmpty();
    }

    /** Cash sale made cheaper before delivery: the money taken stays; the difference is left on the customer's account. */
    @Test
    void cashSaleCheaperLeavesTheDifferenceOnAccount() {
        UUID c = customer();
        var so = order(c, "CASH", null, line(product, "5", "100", "0"));
        sales.editOrder(so.soId(), new SalesDtos.EditOrderRequest(null, List.of(
            new SalesDtos.EditLine(lineOf(so.soId(), product), product, bd("4"), bd("100"), null)), null, null, "one less", null, null));
        fulfilAll(so.soId());
        assertThat(balance(c)).isEqualByComparingTo("-100");   // 100 paid for the one not taken
    }

    /** Customer at the warehouse wants another product: old token cancelled, stock back, new token and challan, books right. */
    @Test
    void changingTheProductsOnATokenMakesANewTokenAndPutsTheOldGoodsBack() {
        UUID c = customer();
        SalesDtos.OrderResult r = order(c, "CREDIT", null, line(product, "10", "100", "10"), line(product2, "4", "50", "0"));
        UUID oldDc = r.challanIds().get(0);
        assertThat(inventory.available(product, warehouse)).isEqualByComparingTo("990");

        Map<String, Object> made = sales.changeTokenProducts(oldDc, new SalesDtos.ChangeTokenRequest(
            List.of(new SalesDtos.EditLine(null, product2, bd("6"), bd("40"), null)), "customer chose another"));

        UUID newDc = (UUID) made.get("dcId");
        assertThat(newDc).isNotEqualTo(oldDc);
        assertThat(made.get("tokenNo")).isNotNull();
        assertThat(inventory.available(product, warehouse)).isEqualByComparingTo("1000");   // back in stock
        assertThat(inventory.available(product2, warehouse)).isEqualByComparingTo("994");
        assertThat(sales.gateView(oldDc).get("status")).isEqualTo("CANCELLED");
        assertThat(sales.orderPickups(r.soId())).extracting(SalesDtos.PickupView::dcId).containsExactly(newDc);
        assertThat(balance(c)).isEqualByComparingTo("240");   // 6 x 40 delivered; the other 4 are still to deliver
        assertThat(jdbc.queryForObject("select sum(debit) - sum(credit) from journal_line", BigDecimal.class)).isEqualByComparingTo("0");
        assertThat(jdbc.queryForObject("select sum(qty_pending) from so_line where so_id = ?", BigDecimal.class, r.soId())).isEqualByComparingTo("4");
        assertThat(sales.generateChallanTokenPdf(newDc, false)).startsWith("%PDF".getBytes());
        assertThat(sales.generateOrderChallanPdf(r.soId(), true, List.of(newDc))).startsWith("%PDF".getBytes());

        sales.markCollected(newDc);   // once the goods are taken it can't change
        assertThatThrownBy(() -> sales.changeTokenProducts(newDc, new SalesDtos.ChangeTokenRequest(
            List.of(new SalesDtos.EditLine(null, product, bd("1"), bd("100"), null)), "again"))).hasMessageContaining("have been taken");
    }

    private void loginAs(UUID id, String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            new AuthPrincipal(id, "x", role, "Test"), null, List.of()));
    }

    /** Another salesperson can't touch the token; a manager or an admin can, and the sale stays with its salesperson. */
    @Test
    void onlyTheSellerAManagerOrAnAdminChangesAToken() {
        UUID other = UUID.randomUUID();
        jdbc.update("insert into app_user (id, username, password_hash, role) values (?,?,?, 'SALESPERSON')", other, "o" + other.toString().substring(0, 8), "x");
        SalesDtos.OrderResult r = order(customer(), "CREDIT", null, line(product, "3", "100", "3"));
        UUID dc = r.challanIds().get(0);
        var req = new SalesDtos.ChangeTokenRequest(List.of(new SalesDtos.EditLine(null, product2, bd("2"), bd("50"), null)), "swap");

        for (String role : List.of("SALESPERSON", "INVENTORY", "ACCOUNTANT", "ACCOUNTS_OFFICER")) {
            loginAs(other, role);
            assertThat(sales.gateView(dc).get("canChange")).as(role).isEqualTo(false);
            UUID token = dc;
            assertThatThrownBy(() -> sales.changeTokenProducts(token, req)).hasMessageContaining("Only the salesperson");
        }
        for (String role : List.of("MANAGER", "ADMIN")) {
            loginAs(other, role);
            assertThat(sales.gateView(dc).get("canChange")).as(role).isEqualTo(true);
            dc = (UUID) sales.changeTokenProducts(dc, req).get("dcId");
            assertThat(jdbc.queryForObject("select salesperson_id from delivery_challan where id = ?", UUID.class, dc)).isEqualTo(user);
        }
        loginAs(user, "SALESPERSON");
        assertThat(sales.gateView(dc).get("canChange")).isEqualTo(true);
    }

    /** An accounts officer enters a sale for a salesperson: that officer may change its products, another may not. */
    @Test
    void thePersonWhoEnteredTheSaleChangesItsToken() {
        UUID officer = UUID.randomUUID(), stranger = UUID.randomUUID();
        for (UUID id : List.of(officer, stranger))
            jdbc.update("insert into app_user (id, username, password_hash, role) values (?,?,?, 'ACCOUNTS_OFFICER')", id, "a" + id.toString().substring(0, 8), "x");
        SalesDtos.OrderResult r = order(customer(), "CREDIT", null, line(product, "3", "100", "3"));
        assertThat(jdbc.queryForObject("select created_by from sales_order where id = ?", UUID.class, r.soId())).isEqualTo(user);
        UUID dc = r.challanIds().get(0);
        jdbc.update("update sales_order set created_by = ? where id = ?", officer, r.soId());
        var req = new SalesDtos.ChangeTokenRequest(List.of(new SalesDtos.EditLine(null, product2, bd("2"), bd("50"), null)), "swap");

        loginAs(stranger, "ACCOUNTS_OFFICER");
        assertThat(sales.gateView(dc).get("canChange")).isEqualTo(false);
        assertThatThrownBy(() -> sales.changeTokenProducts(dc, req)).hasMessageContaining("the person who created it");

        loginAs(officer, "ACCOUNTS_OFFICER");
        assertThat(sales.gateView(dc).get("canChange")).isEqualTo(true);
        UUID fresh = (UUID) sales.changeTokenProducts(dc, req).get("dcId");
        assertThat(sales.gateView(fresh).get("canChange")).isEqualTo(true);   // and again on the new token
        assertThat(jdbc.queryForObject("select salesperson_id from delivery_challan where id = ?", UUID.class, fresh)).isEqualTo(user);
        assertThat(jdbc.queryForObject("select created_by from sales_order where id = ?", UUID.class, r.soId())).isEqualTo(officer);
    }

    /** An accounts officer edits any sale of their own shop and changes its token, at any price, but not over the credit limit; and cancels or closes it. */
    @Test
    void anAccountsOfficerOfTheShopEditsTheSaleAndItsToken() {
        UUID officer = UUID.randomUUID(), outsider = UUID.randomUUID();
        for (UUID id : List.of(officer, outsider))
            jdbc.update("insert into app_user (id, username, password_hash, role) values (?,?,?, 'ACCOUNTS_OFFICER')", id, "f" + id.toString().substring(0, 8), "x");
        jdbc.update("insert into user_shop (user_id, shop_id) values (?,?)", officer, shop);
        UUID c = customer();
        SalesDtos.OrderResult r = order(c, "CREDIT", null, line(product, "3", "100", "3"), line(product2, "4", "50", "0"));
        UUID dc = r.challanIds().get(0), so = r.soId(), done = lineOf(so, product), open = lineOf(so, product2);
        var swap = new SalesDtos.ChangeTokenRequest(List.of(new SalesDtos.EditLine(null, product2, bd("2"), bd("50"), null)), "swap");

        loginAs(outsider, "ACCOUNTS_OFFICER");
        assertThat(sales.gateView(dc).get("canChange")).isEqualTo(false);
        assertThatThrownBy(() -> sales.changeTokenProducts(dc, swap)).hasMessageContaining("Only the salesperson");
        assertThatThrownBy(() -> sales.editOrder(so, edit(done, open, "5"))).hasMessageContaining("not from your shop");
        assertThatThrownBy(() -> sales.closeRest(so, "no")).hasMessageContaining("not from your shop");
        assertThatThrownBy(() -> sales.cancelOrder(so, "no")).hasMessageContaining("not from your shop");

        loginAs(officer, "ACCOUNTS_OFFICER");
        sales.editOrder(so, edit(done, open, "5"));
        assertThat(jdbc.queryForObject("select qty from so_line where id = ?", BigDecimal.class, open)).isEqualByComparingTo("5");
        jdbc.update("update customer set credit_limit = 1000 where id = ?", c);
        assertThatThrownBy(() -> sales.editOrder(so, edit(done, open, "500"))).isInstanceOf(ApiException.class).hasMessageContaining("redit");
        jdbc.update("update customer set credit_limit = 1000000 where id = ?", c);

        assertThat(sales.gateView(dc).get("canChange")).isEqualTo(true);
        jdbc.update("update product set price_lower = 60, price_upper = 70 where id = ?", product2);   // 50 is now outside the band
        UUID fresh = (UUID) sales.changeTokenProducts(dc, swap).get("dcId");
        assertThat(jdbc.queryForObject("select salesperson_id from delivery_challan where id = ?", UUID.class, fresh)).isEqualTo(user);
        assertThat(jdbc.queryForObject("select count(*) from so_line where so_id = ? and price_override_by = 'Test'", Integer.class, so)).isEqualTo(1);
        sales.closeRest(so, "rest not wanted");
        assertThat(jdbc.queryForObject("select sum(qty_pending) from so_line where so_id = ?", BigDecimal.class, so)).isEqualByComparingTo("0");

        loginAs(user, "ADMIN");
        UUID other = order(c, "CREDIT", null, line(product, "2", "100", "0")).soId();
        loginAs(officer, "ACCOUNTS_OFFICER");
        sales.cancelOrder(other, "customer changed mind");
        assertThat(status(other)).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("select sum(debit) - sum(credit) from journal_line", BigDecimal.class)).isEqualByComparingTo("0");
    }

    /** The delivered line as it is, the open one with a new quantity; names itself as the approver, as the screen does. */
    private SalesDtos.EditOrderRequest edit(UUID done, UUID open, String qty) {
        return new SalesDtos.EditOrderRequest(null, List.of(new SalesDtos.EditLine(done, product, bd("3"), bd("100"), null),
            new SalesDtos.EditLine(open, product2, bd(qty), bd("50"), null)), null, null, "correction", "Officer", "Officer");
    }
}
