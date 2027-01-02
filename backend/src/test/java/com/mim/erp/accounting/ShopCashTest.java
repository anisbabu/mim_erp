package com.mim.erp.accounting;

import com.mim.erp.auth.AuthPrincipal;
import com.mim.erp.common.ApiException;
import com.mim.erp.inventory.InventoryService;
import com.mim.erp.sales.SalesDtos;
import com.mim.erp.sales.SalesService;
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

/** Each shop spends from its own cash: expenses, and products bought from outside shops. */
@SpringBootTest
@Testcontainers
class ShopCashTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired ShopCashService shopCash;
    @Autowired ContraService contra;
    @Autowired CashController receipts;
    @Autowired ApprovalService approvals;
    @Autowired LedgerService ledgers;
    @Autowired OfficeReportService books;
    @Autowired StatementService statements;
    @Autowired InventoryService inventory;
    @Autowired SalesService sales;
    @Autowired JdbcTemplate jdbc;

    private static final LocalDate TODAY = LocalDate.now();
    private UUID shop, other, officer, admin, supplier, warehouse, product, labour;

    @BeforeEach
    void setUp() {
        Integer fy = jdbc.queryForObject("select count(*) from financial_year where is_current and ?::date between start_date and end_date",
            Integer.class, TODAY.toString());
        if (fy == null || fy == 0) {
            jdbc.update("update financial_year set is_current = false");
            jdbc.update("insert into financial_year (name, start_date, end_date, is_current) values (?,?,?,true) "
                + "on conflict (name) do update set is_current = true", "Y" + TODAY.getYear(), LocalDate.of(TODAY.getYear(), 1, 1), LocalDate.of(TODAY.getYear(), 12, 31));
        }
        String k = UUID.randomUUID().toString().substring(0, 8);
        shop = shop("A" + k); other = shop("B" + k);
        officer = user("ACCOUNTS_OFFICER"); admin = user("ADMIN");
        jdbc.update("insert into user_shop (user_id, shop_id) values (?,?)", officer, shop);
        supplier = UUID.randomUUID(); warehouse = UUID.randomUUID(); product = UUID.randomUUID();
        jdbc.update("insert into supplier (id, code, name, credit_days) values (?,?,?,7)", supplier, "S" + k, "Outside shop");
        jdbc.update("insert into warehouse (id, code, name) values (?,?,?)", warehouse, "W" + k, "Market");
        jdbc.update("insert into product (id, sku, name, type) values (?,?,?, 'HARDWARE')", product, "P" + k, "Hinge");
        labour = jdbc.queryForObject("select id from account where code = '5200'", UUID.class);
        loginAs(officer, "ACCOUNTS_OFFICER");
    }

    @AfterEach
    void clear() {
        jdbc.update("delete from app_setting where key = 'voucher_approval_limit'");
        SecurityContextHolder.clearContext();
    }

    private UUID shop(String code) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into shop (id, code, name, primary_line) values (?,?,?, 'HARDWARE')", id, code, "Shop " + code);
        return id;
    }

    private UUID user(String role) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into app_user (id, username, password_hash, role) values (?,?,?,?)", id, "u" + id.toString().substring(0, 8), "x", role);
        return id;
    }

    private void loginAs(UUID id, String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            new AuthPrincipal(id, "x", role, "Test"), null, List.of()));
    }

    private static BigDecimal bd(String s) { return new BigDecimal(s); }

    private String cash() { return ledgers.shopCashLedger(shop).getCode(); }

    private void give(String amount) { contra.post(new ContraService.ContraRequest(TODAY, "1000", cash(), bd(amount), null, null), null, null); }

    private BigDecimal net(String code) {
        return jdbc.queryForObject("select coalesce(sum(l.debit - l.credit), 0) from journal_line l join account a on a.id = l.account_id where a.code = ?", BigDecimal.class, code);
    }

    private BigDecimal owed() { return net(ledgers.supplierLedger(supplier).getCode()).negate(); }

    private Map<String, Object> spend(UUID s, String amount) {
        return shopCash.expense(new ShopCashService.ExpenseRequest(s, TODAY, labour, bd(amount), "van"));
    }

    private Map<String, Object> buy(String qty, String price, boolean paidNow) {
        return shopCash.purchase(new ShopCashService.PurchaseRequest(shop, TODAY, supplier, warehouse, null,
            List.of(new ShopCashService.BuyLine(product, bd(qty), bd(price))), paidNow));
    }

    private void balanced() {
        assertThat(jdbc.queryForObject("select sum(debit) - sum(credit) from journal_line", BigDecimal.class)).isEqualByComparingTo("0");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Map<String, Object> m, String key) { return (List<Map<String, Object>>) m.get(key); }

    @Test
    void anExpenseComesOutOfTheShopsOwnCashAndCanBeCancelled() {
        give("5000");
        BigDecimal main = net("1000"), before = net("5200");
        Map<String, Object> e = spend(shop, "500");
        assertThat((String) e.get("voucherNo")).matches("SE#\\d{6}");
        assertThat((BigDecimal) e.get("balance")).isEqualByComparingTo("4500");
        assertThat(net("1000")).isEqualByComparingTo(main);
        assertThat(net("5200").subtract(before)).isEqualByComparingTo("500");
        assertThat((BigDecimal) books.cashBook(cash(), TODAY, TODAY).get("closing")).isEqualByComparingTo("4500");

        assertThatThrownBy(() -> spend(shop, "4500.01")).isInstanceOf(ApiException.class).hasMessageContaining("Not enough shop cash");
        assertThatThrownBy(() -> shopCash.expense(new ShopCashService.ExpenseRequest(shop, TODAY,
            jdbc.queryForObject("select id from account where code = '5000'", UUID.class), bd("1"), null))).hasMessageContaining("not a shop expense");

        UUID id = (UUID) e.get("id");
        assertThatThrownBy(() -> shopCash.cancelExpense(id, " ")).hasMessageContaining("reason");
        assertThat((BigDecimal) shopCash.cancelExpense(id, "typed twice").get("balance")).isEqualByComparingTo("5000");
        assertThatThrownBy(() -> shopCash.cancelExpense(id, "again")).hasMessageContaining("already cancelled");
        assertThat(net("5200")).isEqualByComparingTo(before);
        Map<String, Object> book = shopCash.book(shop, TODAY, TODAY);
        assertThat(list(book, "rows")).hasSize(3).filteredOn(r -> id.equals(r.get("expenseId"))).isNotEmpty()
            .allMatch(r -> Boolean.TRUE.equals(r.get("cancelled")));
        balanced();
    }

    @Test
    void productsFromAnOutsideShopPaidNowOrLaterAreInStockAndCanBeSold() {
        give("1000");
        Map<String, Object> now = buy("5", "100", true);
        assertThat((BigDecimal) now.get("balance")).isEqualByComparingTo("500");
        assertThat(owed()).isEqualByComparingTo("0");
        Map<String, Object> later = buy("10", "100", false);   // more than the cash in hand: fine, it is not paid
        assertThat((BigDecimal) later.get("balance")).isEqualByComparingTo("500");
        assertThat(owed()).isEqualByComparingTo("1000");
        assertThatThrownBy(() -> buy("6", "100", true)).hasMessageContaining("Not enough shop cash");
        assertThat(owed()).isEqualByComparingTo("1000");       // nothing of it was saved
        assertThat(inventory.available(product, warehouse)).isEqualByComparingTo("15");

        buy("1", "200", true);   // pays its own bill, not the older one
        List<Map<String, Object>> bought = list(shopCash.book(shop, TODAY, TODAY), "purchases");
        assertThat(bought).hasSize(3);
        for (Map<String, Object> b : bought)
            assertThat((BigDecimal) b.get("due")).as(b.toString()).isEqualByComparingTo(b.get("id").equals(later.get("poId")) ? "1000" : "0");

        UUID customer = UUID.randomUUID(), seller = user("SALESPERSON");
        jdbc.update("insert into customer (id, code, name, type, credit_days, credit_limit) values (?,?,?, 'PARTY', 0, 100000)", customer, "C" + customer.toString().substring(0, 8), "Cust");
        sales.createOrder(new SalesDtos.CreateOrderRequest(shop, customer, seller, "CREDIT",
            List.of(new SalesDtos.Allocation(product, warehouse, bd("16"), bd("150"), null, null, null, null, null, null, null, null)),
            null, "x", "x", null, null, null, null, null));
        assertThat(inventory.available(product, warehouse)).isEqualByComparingTo("0");
        balanced();
    }

    @Test
    void aPaymentAboveTheApprovalLimitWaitsForPayLater() {
        give("1000");
        approvals.saveLimit(bd("300"));
        assertThatThrownBy(() -> buy("4", "100", true)).hasMessageContaining("Pay later");
        assertThat(buy("4", "100", false).get("paid")).isEqualTo(false);
        assertThat(buy("3", "100", true).get("paid")).isEqualTo(true);
    }

    @Test
    void anOfficerWorksWithTheirOwnShopOnly() {
        give("1000");
        UUID expense = (UUID) spend(shop, "10").get("id");
        assertThat(shopCash.shops()).extracting(s -> s.get("id")).containsExactly(shop);
        assertThatThrownBy(() -> spend(other, "1")).hasMessageContaining("not your shop");
        assertThatThrownBy(() -> shopCash.book(other, TODAY, TODAY)).hasMessageContaining("not your shop");
        loginAs(user("ACCOUNTS_OFFICER"), "ACCOUNTS_OFFICER");
        assertThatThrownBy(() -> shopCash.cancelExpense(expense, "x")).hasMessageContaining("not your shop");
        assertThatThrownBy(() -> buy("1", "1", true)).hasMessageContaining("not your shop");
        loginAs(admin, "ADMIN");
        assertThat(shopCash.shops()).extracting(s -> s.get("id")).contains(shop, other);
        assertThat((BigDecimal) spend(shop, "10").get("balance")).isEqualByComparingTo("980");
    }

    /** A shop's cash book shows its sales (board and hardware apart), expenses and products bought; its balance stays the shop's own cash. */
    @Test
    void theCashBookShowsSalesExpensesAndPurchasesOfTheShop() throws Exception {
        give("1000");
        spend(shop, "100");
        buy("5", "60", true);
        buy("3", "60", false);   // not paid: no cash moved
        UUID board = UUID.randomUUID(), customer = UUID.randomUUID(), seller = user("SALESPERSON");
        jdbc.update("insert into product (id, sku, name, type) values (?,?,?, 'BOARD')", board, "B" + board.toString().substring(0, 8), "Ply");
        inventory.addLayer(board, warehouse, null, bd("10"), bd("200"), TODAY, TODAY, "OPENING", null);
        jdbc.update("insert into customer (id, code, name, type, credit_days, credit_limit) values (?,?,?, 'PARTY', 0, 100000)", customer, "C" + customer.toString().substring(0, 8), "Cust");
        for (String mode : List.of("CASH", "CREDIT"))
            sales.createOrder(new SalesDtos.CreateOrderRequest(shop, customer, seller, mode,
                List.of(new SalesDtos.Allocation(board, warehouse, bd("1"), bd("300"), null), new SalesDtos.Allocation(product, warehouse, bd("2"), bd("100"), null)),
                null, "x", "x", bd("50"), null, null, null, null, null));

        Map<String, Object> book = books.shopCashBook(cash(), TODAY, TODAY);
        assertThat((BigDecimal) book.get("closing")).isEqualByComparingTo("600").isEqualByComparingTo(net(cash()));
        List<Map<String, Object>> rows = list(book, "rows");
        assertThat(rows).extracting(r -> r.get("kind")).containsExactlyInAnyOrder("CONTRA", "PETTY_CASH", "SHOP_PURCHASE", "SALES_DELIVERY", "TO_OFFICE", "TO_OFFICE");
        Map<String, Object> sale = rows.stream().filter(r -> "SALES_DELIVERY".equals(r.get("kind"))).findFirst().orElseThrow();
        assertThat((BigDecimal) sale.get("debit")).isEqualByComparingTo("550");
        assertThat(list(sale, "details")).extracting(d -> d.get("name") + " " + ((BigDecimal) d.get("amount")).intValueExact())
            .containsExactlyInAnyOrder("Cash Sales A/c (Board) -300", "Cash Sales A/c (Hardware) -200", "Transport & Lifting -50");
        assertThat(rows.stream().filter(r -> "TO_OFFICE".equals(r.get("kind"))).map(r -> (BigDecimal) r.get("credit")).reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("550");
        assertThat(text(OfficeReportPdf.cashBook(book, false))).contains("Cash Sales A/c (Board)", "Product buy", "Shop expense", "Sale money to main Cash");
        assertThat(list(books.shopCashBook(ledgers.shopCashLedger(other).getCode(), TODAY, TODAY), "rows")).isEmpty();

        // transport and lifting typed apart are two rows
        jdbc.update("update sales_order set lifting = 20 where id = ?", sale.get("sourceId"));
        Map<String, Object> split = list(books.shopCashBook(cash(), TODAY, TODAY), "rows").stream().filter(r -> "SALES_DELIVERY".equals(r.get("kind"))).findFirst().orElseThrow();
        assertThat(list(split, "details")).extracting(d -> d.get("name") + " " + ((BigDecimal) d.get("amount")).intValueExact())
            .containsExactlyInAnyOrder("Cash Sales A/c (Board) -300", "Cash Sales A/c (Hardware) -200", "Transport -30", "Lifting -20");

        Map<String, Object> all = books.allCashBook(TODAY, TODAY);   // main cash and the shops: money given to a shop is no line
        assertThat((BigDecimal) all.get("closing")).isEqualByComparingTo(jdbc.queryForObject("select sum(l.debit - l.credit) from journal_line l "
            + "where l.account_id in (select id from account where code = '1000' union select cash_account_id from shop)", BigDecimal.class));
        assertThat(list(all, "rows")).extracting(r -> r.get("kind")).contains("PETTY_CASH", "SHOP_PURCHASE", "SALES_DELIVERY").doesNotContain("CONTRA", "TO_OFFICE");
        assertThat(OfficeReportPdf.cashBook(all, true)).isNotEmpty();
        assertThatThrownBy(() -> shopCash.checkCashBook("ALL")).hasMessageContaining("own shop");
    }

    /** Money a shop takes from a customer is in that shop's cash book and goes to main Cash; a receipt without a shop is in no shop's book. */
    @Test
    void aReceiptIsInTheCashBookOfTheShopThatTookIt() {
        UUID customer = UUID.randomUUID();
        jdbc.update("insert into customer (id, code, name, type, credit_days, credit_limit) values (?,?,?, 'PARTY', 0, 100000)", customer, "C" + customer.toString().substring(0, 8), "Cust");
        BigDecimal main = net("1000");
        Payment p = (Payment) receipts.payment(receipt(customer, "700", "CASH", shop));
        receipts.payment(receipt(customer, "50", "CASH", null));
        receipts.payment(receipt(customer, "60", "BANK", shop));   // not cash
        assertThat(net("1000").subtract(main)).isEqualByComparingTo("750");
        Map<String, Object> book = books.shopCashBook(cash(), TODAY, TODAY);
        assertThat(list(book, "rows")).extracting(r -> r.get("kind")).containsExactly("RECEIPT", "TO_OFFICE");
        assertThat(list(book, "rows").get(0).get("voucher")).isEqualTo(p.getVoucherNo());
        assertThat((BigDecimal) book.get("totalDebit")).isEqualByComparingTo("700");
        assertThat((BigDecimal) book.get("closing")).isEqualByComparingTo("0");
        assertThat(list(books.allCashBook(TODAY, TODAY), "rows")).filteredOn(r -> p.getId().equals(r.get("sourceId")))
            .singleElement().satisfies(r -> assertThat(r.get("shop")).isEqualTo(jdbc.queryForObject("select name from shop where id = ?", String.class, shop)));
        assertThatThrownBy(() -> receipts.payment(receipt(customer, "1", "CASH", other))).hasMessageContaining("not your shop");
        balanced();
    }

    private static CashController.PaymentRequest receipt(UUID customer, String amount, String method, UUID shop) {
        return new CashController.PaymentRequest("IN", "CUSTOMER", customer, TODAY, bd(amount), null, method, null, null, null, null, null, null, null, null, shop, false);
    }

    private static String text(byte[] pdf) throws Exception {
        return new com.lowagie.text.pdf.parser.PdfTextExtractor(new com.lowagie.text.pdf.PdfReader(pdf)).getTextFromPage(1);
    }

    @Test
    void expensesAndPurchasesPrintAsProof() throws Exception {
        give("1000");
        Map<String, Object> e = spend(shop, "250");
        UUID expense = (UUID) e.get("id");
        assertThat(text(shopCash.expensePdf(expense, false))).contains("EXPENSE VOUCHER", (String) e.get("voucherNo"), "250.00", "van", "Received by", "Authorised by")
            .doesNotContain("CANCELLED");
        Map<String, Object> paid = buy("5", "100", true), later = buy("2", "100", false);
        assertThat(text(shopCash.purchasePdf((UUID) paid.get("poId"), false))).contains("PURCHASE VOUCHER", "Outside shop", "Hinge", "500.00",
            (String) paid.get("voucherNo")).doesNotContain("Due");
        assertThat(text(shopCash.purchasePdf((UUID) later.get("poId"), false))).contains("Due", "200.00").doesNotContain("Payment voucher no.");
        assertThat(shopCash.purchasePdf((UUID) later.get("poId"), true)).isNotEmpty();
        assertThat(shopCash.expensePdf(expense, true)).isNotEmpty();
        shopCash.cancelExpense(expense, "typed twice");
        assertThat(text(shopCash.expensePdf(expense, false))).contains("CANCELLED", "typed twice");

        loginAs(user("ACCOUNTS_OFFICER"), "ACCOUNTS_OFFICER");   // another shop's officer
        assertThatThrownBy(() -> shopCash.expensePdf(expense, false)).hasMessageContaining("not your shop");
        assertThatThrownBy(() -> shopCash.purchasePdf((UUID) paid.get("poId"), false)).hasMessageContaining("not your shop");
    }

    /** Money given to a shop is still cash: the balance sheet's cash does not move, and an unknown ledger has no cash book. */
    @Test
    void shopCashIsCashInTheStatements() {
        BigDecimal before = cashOnTheBalanceSheet();
        give("700");
        assertThat(cashOnTheBalanceSheet()).isEqualByComparingTo(before);
        spend(shop, "200");
        assertThat(cashOnTheBalanceSheet()).isEqualByComparingTo(before.subtract(bd("200")));
        assertThatThrownBy(() -> books.cashBook("5200", TODAY, TODAY)).isInstanceOf(ApiException.class);
    }

    private BigDecimal cashOnTheBalanceSheet() {
        return list(statements.financialPosition(null), "rows").stream().filter(r -> "Cash and cash equivalents".equals(r.get("label")))
            .map(r -> new BigDecimal(String.valueOf(r.get("amount")))).findFirst().orElse(BigDecimal.ZERO);
    }
}
