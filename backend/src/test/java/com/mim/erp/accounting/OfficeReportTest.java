package com.mim.erp.accounting;

import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import com.mim.erp.auth.AuthPrincipal;
import com.mim.erp.inventory.InventoryService;
import com.mim.erp.sales.SalesDtos;
import com.mim.erp.sales.SalesService;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Cash Book (Detail) and Debtor Wise Profitability must agree with the ledgers. */
@SpringBootTest
@Testcontainers
class OfficeReportTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired OfficeReportService reports;
    @Autowired ReportService books;
    @Autowired SupplierSalesService supplierSales;
    @Autowired SalesService sales;
    @Autowired CashService cash;
    @Autowired InventoryService inventory;
    @Autowired JdbcTemplate jdbc;

    private static final LocalDate TODAY = LocalDate.now();
    private UUID shop, warehouse, product, user, party, year;

    @BeforeEach
    void setUp() {
        int y = TODAY.getMonthValue() >= 7 ? TODAY.getYear() : TODAY.getYear() - 1;
        jdbc.update("update financial_year set is_current = false");
        jdbc.update("insert into financial_year (name, start_date, end_date, is_current) values (?,?,?,true) "
            + "on conflict (name) do update set is_current = true", y + "-" + (y + 1), LocalDate.of(y, 7, 1), LocalDate.of(y + 1, 6, 30));
        year = jdbc.queryForObject("select id from financial_year where is_current", UUID.class);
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
        party = customer("Alpha Traders " + k, customer("EVENTS " + k, null));
    }

    @AfterEach
    void clearAuth() { SecurityContextHolder.clearContext(); }

    private UUID customer(String name, UUID parent) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into customer (id, code, name, type, credit_days, credit_limit, parent_id) values (?,?,?, 'PARTY', 0, 1000000, ?)",
            id, "C" + id.toString().substring(0, 8), name, parent);
        return id;
    }

    /** Two pieces at 100, cost 60 each, delivered now. */
    private void sell(String mode) {
        sales.createOrder(new SalesDtos.CreateOrderRequest(shop, party, user, mode,
            List.of(new SalesDtos.Allocation(product, warehouse, new BigDecimal("2"), new BigDecimal("100"), null)),
            null, "test", "test", null, "Dhaka", "01700-000000", null, null, null));
    }

    private void receive(String amount, String discount) {
        cash.voucher(new CashService.VoucherRequest("IN", "CUSTOMER", party, TODAY, new BigDecimal(amount), new BigDecimal(discount),
            "CASH", "1000", null, null, null, null, List.of(), null, null));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> row(Map<String, Object> rep) {
        return ((List<Map<String, Object>>) rep.get("groups")).stream().flatMap(g -> OfficeReportService.rowsOf(g).stream())
            .filter(r -> party.equals(r.get("id"))).findFirst().orElseThrow();
    }

    private static void money(Map<String, Object> m, String key, String expected) {
        assertThat((BigDecimal) m.get(key)).as(key).isEqualByComparingTo(expected);
    }

    @Test
    void profitabilityLineTiesToTheCustomersLedger() throws Exception {
        sell("CREDIT");
        sell("CASH");
        receive("150", "10");
        UUID ledger = jdbc.queryForObject("select id from account where party_id = ?", UUID.class, party);
        jdbc.update("insert into opening_balance (id, financial_year_id, account_id, debit, credit) values (gen_random_uuid(), ?, ?, 500, 0)", year, ledger);

        // a range that begins before the financial year still finds the opening balance
        for (LocalDate from : List.of(TODAY, TODAY.minusYears(1))) {
            Map<String, Object> rep = reports.debtorProfit(from, TODAY, "name"), r = row(rep);
            money(r, "opening", "500"); money(r, "qty", "4"); money(r, "bill", "400"); money(r, "total", "900");
            money(r, "collection", "350"); money(r, "adjCr", "10"); money(r, "totalCollection", "360");
            money(r, "cost", "240"); money(r, "profit", "160"); money(r, "closing", "540");
        }
        money(books.ledger(ledger, TODAY, TODAY), "closingBalance", "540");
        String pdf = new PdfTextExtractor(new PdfReader(OfficeReportPdf.debtorProfit(reports.debtorProfit(TODAY, TODAY, "group"), false))).getTextFromPage(1);
        assertThat(pdf).contains("Debtor Wise Profitability Statement", "Grand Total");
    }

    /** Two suppliers on one bill with a discount and transport: the report splits the goods and still ties to the sales register. */
    @Test
    void supplierSalesTieToTheSalesRegister() throws Exception {
        UUID other = UUID.randomUUID();
        jdbc.update("insert into product (id, sku, name, type) values (?,?,?, 'HARDWARE')", other, "Q" + other.toString().substring(0, 8), "Test board");
        jdbc.update("update product set supplier_tag = 'SUPER' where id = ?", product);
        inventory.addLayer(other, warehouse, null, new BigDecimal("100"), new BigDecimal("60"), TODAY, TODAY, "OPENING", null);
        sales.createOrder(new SalesDtos.CreateOrderRequest(shop, party, user, "CREDIT", List.of(
            new SalesDtos.Allocation(product, warehouse, new BigDecimal("3"), new BigDecimal("100"), new BigDecimal("20")),
            new SalesDtos.Allocation(other, warehouse, new BigDecimal("1"), new BigDecimal("50"), null)),
            "test", "test", "test", new BigDecimal("40"), "Dhaka", "01700-000000", null, null, null));
        sell("CASH");

        SupplierSalesService.Customer c = supplierSales.customers(TODAY, TODAY, List.of(party)).get(0);
        assertThat(c.bills()).isEqualTo(2);
        assertThat(c.suppliers()).extracting(SupplierSalesService.Supplier::name).containsExactly("SUPER", SupplierSalesService.NO_SUPPLIER);
        assertThat(c.suppliers().get(0).amount()).isEqualByComparingTo("480");   // 300 - 20 + 200
        assertThat(c.suppliers().get(0).bills()).isEqualTo(2);
        assertThat(c.suppliers().get(1).amount()).isEqualByComparingTo("50");
        @SuppressWarnings("unchecked") Map<String, Object> total = (Map<String, Object>) books.salesRegister(TODAY, TODAY, "ALL", List.of(party)).get("total");
        assertThat(c.net()).isEqualByComparingTo((BigDecimal) total.get("net")).isEqualByComparingTo("570");

        assertThat(supplierSales.list(TODAY, TODAY, true)).anySatisfy(m -> assertThat(m.get("id")).isEqualTo(party));
        assertThat(supplierSales.customers(TODAY, TODAY, List.of(UUID.randomUUID()))).isEmpty();
        for (boolean bn : new boolean[]{false, true}) {
            byte[] one = supplierSales.print(new SupplierSalesService.PdfRequest(List.of(party), TODAY, TODAY, true, false), bn);
            if (!bn) assertThat(new PdfTextExtractor(new PdfReader(one)).getTextFromPage(1)).contains("Supplier-wise Sales Report", "Alpha Traders", "SUPER - Bill-wise", "570.00");
        }
        var zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(
            supplierSales.print(new SupplierSalesService.PdfRequest(List.of(party), TODAY, TODAY, false, true), false)));
        assertThat(zip.getNextEntry().getName()).startsWith("Alpha Traders").endsWith(".pdf");
        assertThatThrownBy(() -> supplierSales.print(new SupplierSalesService.PdfRequest(List.of(), TODAY, TODAY, true, false), false)).hasMessageContaining("at least one");
    }

    @Test
    void cashBookListsTheOtherSideAndTiesToTheCashLedger() throws Exception {
        sell("CASH");
        receive("150", "10");
        Map<String, Object> rep = reports.cashBook("1000", TODAY, TODAY);
        UUID cashLedger = jdbc.queryForObject("select id from account where code = '1000'", UUID.class);
        Map<String, Object> gl = books.ledger(cashLedger, TODAY, TODAY);
        assertThat((BigDecimal) rep.get("closing")).isEqualByComparingTo((BigDecimal) gl.get("closingBalance"));
        assertThat((BigDecimal) rep.get("totalDebit")).isEqualByComparingTo((BigDecimal) gl.get("totalDebit"));

        for (Map<String, Object> r : OfficeReportService.rowsOf(rep)) {   // the details always add up to the cash
            BigDecimal sum = OfficeReportService.details(r).stream().map(d -> (BigDecimal) d.get("amount")).reduce(BigDecimal.ZERO, BigDecimal::add);
            assertThat(sum.negate()).isEqualByComparingTo(((BigDecimal) r.get("debit")).subtract((BigDecimal) r.get("credit")));
        }
        assertThat(OfficeReportService.rowsOf(rep)).anySatisfy(r -> {
            assertThat(r.get("kind")).isEqualTo("SALES_DELIVERY");
            assertThat(OfficeReportService.details(r)).singleElement().satisfies(d -> assertThat(d.get("name")).isEqualTo("Cash Sales A/c (Hardware)"));
        }).anySatisfy(r -> {
            assertThat(String.valueOf(r.get("voucher"))).startsWith("RV#");
            assertThat(OfficeReportService.details(r)).hasSize(2);   // the customer, and the discount allowed
        });
        String pdf = new PdfTextExtractor(new PdfReader(OfficeReportPdf.cashBook(rep, false))).getTextFromPage(1);
        assertThat(pdf).contains("Cash Book (Detail)", "As per Details", "Closing Balance");
    }

    @Test
    void salesRegisterPrintsLikeTheOldSoftware() throws Exception {
        for (String mode : List.of("CREDIT", "CASH"))
            sales.createOrder(new SalesDtos.CreateOrderRequest(shop, party, user, mode,
                List.of(new SalesDtos.Allocation(product, warehouse, new BigDecimal("2"), new BigDecimal("100"), new BigDecimal("5"))),
                null, "test", "Boni", new BigDecimal("50"), null, null, null, null, null));
        Map<String, Object> register = books.salesRegister(TODAY, TODAY, "ALL");
        List<Map<String, Object>> bills = ReportService.billsInOrder(register);
        assertThat(bills).extracting(b -> (String) b.get("refNo")).isSorted();
        assertThat(bills).extracting(b -> b.get("mode")).contains("CREDIT", "CASH");

        PdfReader pdf = new PdfReader(OfficeReportPdf.salesRegister(register, "ALL", false));
        StringBuilder text = new StringBuilder();
        for (int i = 1; i <= pdf.getNumberOfPages(); i++) text.append(new PdfTextExtractor(pdf).getTextFromPage(i));
        assertThat(text.toString()).contains("Sales Register", "Qty", "Additional", "Gross Amount", "Test hinge", "Sub Total :", "*Transport & Lifting", "Less: Discount (Boni)",
            "Net Total :", "245.00", "Total Add :", "Total Less :", "Grand Net Total :").doesNotContain("Credit sales", "Cash sales", "in BDT", "Qty/Unit", " Per ", "2.00");
        assertThat(OfficeReportPdf.salesRegister(register, "CREDIT", true)).isNotEmpty();
    }

    /** 4% on the line and 60 Taka off the whole bill are two discounts on the register, as on the invoice. */
    @Test
    void salesRegisterKeepsLineAndBillDiscountApart() throws Exception {
        var order = sales.createOrder(new SalesDtos.CreateOrderRequest(shop, party, user, "CREDIT", List.of(
                new SalesDtos.Allocation(product, null, new BigDecimal("10"), new BigDecimal("1000"), new BigDecimal("460"), null, null, null, null, null, null, null, new BigDecimal("4"))),
            null, "test", "Boni", BigDecimal.ZERO, null, null, null, null, null));
        Map<String, Object> register = books.salesRegister(TODAY, TODAY, "ALL");
        var bill = ReportService.billsInOrder(register).stream().filter(b -> order.soId().equals(b.get("id"))).findFirst().orElseThrow();
        assertThat((BigDecimal) bill.get("discount")).isEqualByComparingTo("460");
        assertThat((BigDecimal) bill.get("lineDiscount")).isEqualByComparingTo("400");
        assertThat((BigDecimal) bill.get("net")).isEqualByComparingTo("9540");
        PdfReader pdf = new PdfReader(OfficeReportPdf.salesRegister(register, "ALL", false));
        StringBuilder text = new StringBuilder();
        for (int i = 1; i <= pdf.getNumberOfPages(); i++) text.append(new PdfTextExtractor(pdf).getTextFromPage(i));
        assertThat(text.toString()).contains("Less: Discount on lines (Boni)", "-400.00", "Less: Discount (Boni)", "-60.00", "9,540.00");
    }

    /** A Custom set is one row on the customer's bill, but the register lists every product in it, Pasting too. */
    @Test
    @SuppressWarnings("unchecked")
    void salesRegisterListsEveryProductOfASet() {
        UUID pasting = UUID.randomUUID();
        jdbc.update("insert into product (id, sku, name, type, unit, is_service) values (?,?,?, 'HARDWARE', 'PCS', true)",
            pasting, "S" + pasting.toString().substring(0, 8), "Test pasting");
        var order = sales.createOrder(new SalesDtos.CreateOrderRequest(shop, party, user, "CREDIT", List.of(
                new SalesDtos.Allocation(product, null, new BigDecimal("2"), new BigDecimal("100"), null, 1, "Board set", "সেট", new BigDecimal("3"), null, null),
                new SalesDtos.Allocation(pasting, null, new BigDecimal("3"), new BigDecimal("50"), null, 1, "Board set", "সেট", new BigDecimal("3"), null, null)),
            null, "test", "Boni", BigDecimal.ZERO, null, null, null, null, null));

        var bill = ReportService.billsInOrder(books.salesRegister(TODAY, TODAY, "ALL")).stream()
            .filter(b -> order.soId().equals(b.get("id"))).findFirst().orElseThrow();
        var lines = (List<Map<String, Object>>) bill.get("lines");
        assertThat(lines).extracting(l -> l.get("name")).hasSize(2).contains("Test pasting").doesNotContain("Board set");
        assertThat(lines).extracting(l -> l.get("unit")).doesNotContain("SET");
        assertThat(lines).extracting(l -> ((BigDecimal) l.get("rate")).intValueExact()).containsExactly(100, 50);
        assertThat((BigDecimal) bill.get("qty")).isEqualByComparingTo("5");
        assertThat((BigDecimal) bill.get("net")).isEqualByComparingTo("350");
    }
}
