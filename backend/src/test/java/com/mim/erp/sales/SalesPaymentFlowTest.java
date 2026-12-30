package com.mim.erp.sales;

import com.mim.erp.accounting.BillService;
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

/**
 * The delivery is the invoice: a sales order is CLOSED once everything is delivered and every invoice on it
 * is settled, and goes back to DELIVERED / INVOICED when a receipt match is undone.
 */
@SpringBootTest
@Testcontainers
class SalesPaymentFlowTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired SalesService sales;
    @Autowired SalesReturnService returns;
    @Autowired InventoryService inventory;
    @Autowired LedgerService ledgers;
    @Autowired BillService bills;
    @Autowired JdbcTemplate jdbc;
    @Autowired SoStatusService soStatus;
    @Autowired com.mim.erp.accounting.CashService cash;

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

    private UUID customer() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into customer (id, code, name, type, credit_days, credit_limit) values (?,?,?, 'PARTY', 0, 1000000)",
            id, "C" + id.toString().substring(0, 8), "Test customer");
        return id;
    }

    private static BigDecimal bd(String s) { return new BigDecimal(s); }

    private SalesDtos.Allocation now(String qty, String price, String disc) {
        return new SalesDtos.Allocation(product, warehouse, bd(qty), bd(price), disc == null ? null : bd(disc));
    }

    private SalesDtos.Allocation later(String qty, String price, String disc) {
        return new SalesDtos.Allocation(product, null, bd(qty), bd(price), disc == null ? null : bd(disc));
    }

    private SalesDtos.OrderResult order(UUID customer, String mode, String transport, SalesDtos.Allocation... a) {
        return sales.createOrder(new SalesDtos.CreateOrderRequest(shop, customer, user, mode, List.of(a),
            null, "test", "test", transport == null ? null : bd(transport), null, null, null, null));
    }

    @Test
    void transportAndLiftingPrintOnTheirOwnRows() {
        UUID c = customer();
        var split = sales.createOrder(new SalesDtos.CreateOrderRequest(shop, c, user, "CREDIT", List.of(now("5", "100", null)),
            null, "test", "test", bd("70"), null, null, null, bd("30")));
        assertThat(split.totalValue()).isEqualByComparingTo("570");
        assertThat(text(sales.generateInvoicePdf(split.soId(), false)))
            .contains("Add: *Transport", "40.00", "Add: *Lifting", "30.00", "570.00").doesNotContain("Transport & Lifting");

        // a sale typed as one amount keeps the combined row
        assertThat(text(sales.generateInvoicePdf(order(c, "CREDIT", "70", now("5", "100", null)).soId(), false)))
            .contains("Add: *Transport & Lifting");

        // the same two rows on a discount invoice
        var pct = new SalesDtos.Allocation(product, null, bd("5"), bd("100"), bd("20"), null, null, null, null, null, null, null, bd("4"));
        var both = sales.createOrder(new SalesDtos.CreateOrderRequest(shop, c, user, "CREDIT", List.of(pct),
            null, "test", "test", bd("2400"), null, null, null, bd("1200")));
        byte[] pdf = sales.generateInvoicePdf(both.soId(), false);
        assertThat(text(pdf)).contains("New Price", "Add: *Transport", "Add: *Lifting", "1,200.00", "2,880.00").doesNotContain("Transport & Lifting");
        assertThat(sales.generateInvoicePdf(both.soId(), true)).isNotEmpty();

        assertThatThrownBy(() -> sales.createOrder(new SalesDtos.CreateOrderRequest(shop, c, user, "CREDIT",
                List.of(now("5", "100", null)), null, "test", "test", bd("20"), null, null, null, bd("30"))))
            .isInstanceOf(ApiException.class).hasMessageContaining("cannot be negative");
    }

    @Test
    void discountSaleInvoiceShowsRatePercentAndNewPrice() throws Exception {
        UUID c = customer();
        // 4% on the line, plus 60 Taka off the whole bill
        var a = new SalesDtos.Allocation(product, null, bd("20"), bd("2600"), bd("2140.00"), null, null, null, null, null, null, null, bd("4"));
        var sale = order(c, "CREDIT", "1200", a);
        assertThat(sale.totalValue()).isEqualByComparingTo("51060");
        byte[] pdf = sales.generateInvoicePdf(sale.soId(), false);
        assertThat(text(pdf)).contains("Rate", "4%", "New Price", "2,600.00", "2,496.00", "49,920.00", "Sub Total", "Less: Discount", "-60.00",
            "Add: *Transport & Lifting", "1,200.00", "Invoice Total", "51,060.00", "Discount already given in New Price", "2,080.00", "Total Discount Given", "2,140.00", "Fifty One Thousand Sixty Only");
        assertThat(sales.generateInvoicePdf(sale.soId(), true)).isNotEmpty();

        // editing the quantity keeps the %; editing the discount works out a new one
        UUID line = jdbc.queryForObject("select id from so_line where so_id = ?", UUID.class, sale.soId());
        sales.editOrder(sale.soId(), new SalesDtos.EditOrderRequest(null, List.of(new SalesDtos.EditLine(line, product, bd("10"), bd("2600"), bd("1070"))), null, null, "less", null, null));
        assertThat(text(sales.generateInvoicePdf(sale.soId(), false))).contains("4%", "24,960.00", "-30.00");
        sales.editOrder(sale.soId(), new SalesDtos.EditOrderRequest(null, List.of(new SalesDtos.EditLine(line, product, bd("10"), bd("2600"), bd("1300"))), null, null, "more", null, null));
        assertThat(text(sales.generateInvoicePdf(sale.soId(), false))).contains("5%", "2,470.00", "24,700.00").doesNotContain("Less: Discount");

        // a Taka discount on a normal sale needs no % and no New Price
        assertThat(text(sales.generateInvoicePdf(order(c, "CREDIT", null, later("5", "100", "25")).soId(), false)))
            .contains("Rate", "Less: Discount", "-25.00", "475.00", "Payment Mode", "Credit").doesNotContain("New Price", "Total Discount Given");
        assertThat(text(sales.generateInvoicePdf(order(c, "CASH", null, later("5", "100", null)).soId(), false))).contains("Payment Mode", "Cash");
    }

    private void fulfil(UUID soId, String qty) {
        UUID line = jdbc.queryForObject("select id from so_line where so_id = ? and qty_pending > 0 order by line_no limit 1",
            UUID.class, soId);
        sales.fulfillOrder(soId, new SalesDtos.FulfillRequest(List.of(new SalesDtos.FulfillLine(line, warehouse, bd(qty)))));
    }

    private void receive(UUID customer, String amount) {
        cash.voucher(new com.mim.erp.accounting.CashService.VoucherRequest("IN", "CUSTOMER", customer, TODAY, bd(amount), null,
            "CASH", null, null, null, null, null, null, null, null));
    }

    private static String text(byte[] pdf) {
        try { return new com.lowagie.text.pdf.parser.PdfTextExtractor(new com.lowagie.text.pdf.PdfReader(pdf)).getTextFromPage(1); }
        catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    private String status(UUID soId) { return jdbc.queryForObject("select status from sales_order where id = ?", String.class, soId); }
    private Map<String, Object> progress(UUID soId) { return soStatus.progress(List.of(soId)).get(soId); }

    @Test
    void creditOrderClosesWhenFullyPaidAndReopensWhenUnmatched() {
        UUID c = customer();
        var r = order(c, "CREDIT", null, now("10", "100", null));
        assertThat(status(r.soId())).isEqualTo("DELIVERED");
        assertThat(progress(r.soId()).get("payStatus")).isEqualTo("UNPAID");
        assertThat((BigDecimal) progress(r.soId()).get("invoiced")).isEqualByComparingTo("1000");

        receive(c, "400");
        assertThat(progress(r.soId()).get("payStatus")).isEqualTo("PARTIAL");
        assertThat((BigDecimal) progress(r.soId()).get("remaining")).isEqualByComparingTo("600");
        assertThat(status(r.soId())).isEqualTo("DELIVERED");

        receive(c, "600");
        assertThat(progress(r.soId()).get("payStatus")).isEqualTo("PAID");
        assertThat(status(r.soId())).isEqualTo("CLOSED");

        assertThat(soStatus.invoices(c)).singleElement()
            .satisfies(i -> assertThat(i.get("pay_status")).isEqualTo("PAID"));

        UUID item = jdbc.queryForObject("select item_id from customer_invoice where so_id = ?", UUID.class, r.soId());
        bills.unmatch(item);
        assertThat(status(r.soId())).isEqualTo("DELIVERED");
    }

    @Test
    void cashOrderDeliveredInFullClosesAtOnce() {
        UUID c = customer();
        var r = order(c, "CASH", null, now("3", "100", null));
        assertThat(status(r.soId())).isEqualTo("CLOSED");
        assertThat(progress(r.soId()).get("payStatus")).isEqualTo("PAID");
    }

    @Test
    void cashPaysItsOwnSaleAndNeverAnOlderCreditBill() throws Exception {
        UUID c = customer();
        var old = order(c, "CREDIT", null, now("5", "100", null));          // still owed: 500
        var paid = order(c, "CASH", null, later("4", "100", null));          // 400 in cash, goods later
        assertThat(progress(old.soId()).get("payStatus")).isEqualTo("UNPAID");
        var next = order(c, "CREDIT", null, now("1", "100", null));          // a new bill does not take it either
        assertThat(progress(next.soId()).get("payStatus")).isEqualTo("UNPAID");

        fulfil(paid.soId(), "1");
        assertThat(progress(paid.soId()).get("payStatus")).isEqualTo("PAID");
        fulfil(paid.soId(), "3");
        assertThat(status(paid.soId())).isEqualTo("CLOSED");
        assertThat(status(old.soId())).isEqualTo("DELIVERED");
        String slip = text(sales.generateInvoicePdf(paid.soId(), false));   // the sale's own total, never the customer's balance
        assertThat(slip).contains("SALES INVOICE", "Invoice Total", "400.00", "In Word", "Thank you")
            .doesNotContain("Previous Balance", "Advance Balance", "This Invoice", "Cash Deposit", "Balance Due", "500.00");
        // the printed copy: same slip, in the middle of a Letter sheet, because the shop printers know no smaller paper
        byte[] print = com.mim.erp.common.PdfKit.onLetter(sales.generateInvoicePdf(paid.soId(), false));
        assertThat(new com.lowagie.text.pdf.PdfReader(print).getPageSize(1).getWidth()).isEqualTo(612f);
        String challan = text(sales.generateOrderChallanPdf(paid.soId(), false, null));   // goods and quantities only
        assertThat(challan).contains("DELIVERY CHALLAN", "Product", "Qty")
            .doesNotContain("Warehouse:", "Unit Price", "This Invoice", "Balance Due", "400.00");
        String token = text(sales.generateWarehouseTokenPdf(paid.soId(), false, null));   // per-warehouse page, no money
        assertThat(token).contains("TOKEN", "WAREHOUSE", "Product", "Qty")
            .doesNotContain("Unit Price", "This Invoice", "Balance Due", "400.00");

        bills.rebuild();
        assertThat(progress(paid.soId()).get("payStatus")).isEqualTo("PAID");
        assertThat(progress(old.soId()).get("payStatus")).isEqualTo("UNPAID");

        assertThat(soStatus.invoices(c)).filteredOn(i -> paid.soNo().equals(i.get("bill_no"))).hasSize(2).allSatisfy(i -> {
            assertThat((String) i.get("challan_no")).matches("CN#\\d{6}");
            assertThat((List<?>) i.get("paid_by")).singleElement().satisfies(p -> assertThat(((Map<?, ?>) p).get("kind")).isEqualTo("CASH"));
        });

        receive(c, "600");   // an ordinary receipt still pays the oldest bills
        assertThat(soStatus.invoices(c)).filteredOn(i -> old.soNo().equals(i.get("bill_no"))).singleElement().satisfies(i ->
            assertThat((String) ((Map<?, ?>) ((List<?>) i.get("paid_by")).get(0)).get("no")).matches("RV#\\d{6}"));
        assertThat(status(old.soId())).isEqualTo("CLOSED");
        assertThat(status(next.soId())).isEqualTo("CLOSED");
    }

    @Test
    void paidForWhatIsDeliveredButNotAllDeliveredStaysOpen() {
        UUID c = customer();
        var r = order(c, "CREDIT", null, now("4", "100", null), later("6", "100", null));
        receive(c, "400");
        assertThat(progress(r.soId()).get("deliveryStatus")).isEqualTo("PARTIAL");
        assertThat(status(r.soId())).isEqualTo("PARTIALLY_DELIVERED");

        fulfil(r.soId(), "6");
        // collected in two parts: each pickup has its own token number
        assertThat(jdbc.queryForList("select token_no from delivery_challan where so_id = ?", String.class, r.soId()))
            .hasSize(2).doesNotHaveDuplicates().allMatch(n -> n.matches("TN#\\d{6}"));
        assertThat(sales.orderTokenFileName(r.soId(), null)).matches("Token-\\d{6}-\\d{6}\\.pdf");
        assertThat(jdbc.queryForList("select dc_no from delivery_challan where so_id = ?", String.class, r.soId()))
            .hasSize(2).doesNotHaveDuplicates().allMatch(n -> n.matches("CN#\\d{6}"));
        assertThat(SalesService.shortDocNo("CN#000028")).isEqualTo(SalesService.shortDocNo("DC-2026-000028")).isEqualTo("28");
        assertThat(List.of("SO-2026-000023", "SO-000024", "DC-2026-000027", "SC#000009", "PV-000008", "CN-2026-000001", "SI#000025")
            .stream().map(com.mim.erp.common.PdfKit::docNo)).containsExactly("SI#000023", "SI#000024", "CN#000027", "TN#000009",
                "PV#000008", "CN-2026-000001", "SI#000025");   // a credit note is not a challan
        assertThat(sales.invoiceFileName(r.soId())).matches("Invoice-\\d{6}\\.pdf");
        assertThat(SalesService.fileName("challan", List.of("DC-2026-000027"))).isEqualTo("challan-000027.pdf");
        assertThat(status(r.soId())).isEqualTo("DELIVERED");      // the last 600 is not paid yet
        receive(c, "600");
        assertThat(status(r.soId())).isEqualTo("CLOSED");
    }

    @Test
    void dayEndInvoiceClosesWhenPaidAndReopensAsInvoiced() {
        UUID c = customer();
        sales.issueChallan(new SalesDtos.IssueChallanRequest(shop, c, user, warehouse, List.of(now("5", "100", null)), "test", null));
        var inv = sales.consolidate(new SalesDtos.ConsolidateRequest(c, "CREDIT", null, null, null, bd("20"), null, null, null));
        assertThat(status(inv.soId())).isEqualTo("INVOICED");
        assertThat((BigDecimal) progress(inv.soId()).get("invoiced")).isEqualByComparingTo("520");

        receive(c, "520");
        assertThat(status(inv.soId())).isEqualTo("CLOSED");
        UUID item = jdbc.queryForObject("select item_id from customer_invoice where so_id = ? order by amount desc limit 1", UUID.class, inv.soId());
        bills.unmatch(item);
        assertThat(status(inv.soId())).isEqualTo("INVOICED");
    }

    @Test
    void cashDayEndInvoiceClosesAtOnce() {
        UUID c = customer();
        sales.issueChallan(new SalesDtos.IssueChallanRequest(shop, c, user, warehouse, List.of(now("2", "100", null)), "test", null));
        var inv = sales.consolidate(new SalesDtos.ConsolidateRequest(c, "CASH", null, null, null, null, null, null, null));
        assertThat(status(inv.soId())).isEqualTo("CLOSED");
    }

    @Test
    void dayEndInvoiceLeavesOutChallansOfOrderFirstSales() {
        UUID c = customer();
        var paid = order(c, "CASH", null, now("3", "100", null));          // delivered at the order
        var later = order(c, "CASH", null, later("2", "100", null));
        fulfil(later.soId(), "2");                                         // delivered from the orders screen
        assertThat(sales.openChallans()).noneMatch(d -> c.equals(d.getCustomerId()));
        assertThat(sales.openChallanLines(c)).isEmpty();
        assertThatThrownBy(() -> sales.consolidate(new SalesDtos.ConsolidateRequest(c, "CASH", null, null, null, null, null, null, null)))
            .isInstanceOf(ApiException.class).hasMessageContaining("No open challans");

        var dc = sales.issueChallan(new SalesDtos.IssueChallanRequest(shop, c, user, warehouse, List.of(now("1", "100", null)), "test", null));
        // the token prints before there is a sales order
        assertThat(text(sales.generateChallanTokenPdf(dc.getId(), false))).contains(dc.getTokenNo()).doesNotContain("Sales Invoice");
        assertThat(sales.generateChallanTokenPdf(dc.getId(), true)).isNotEmpty();
        var inv = sales.consolidate(new SalesDtos.ConsolidateRequest(c, "CASH", null, null, null, null, null, null, null));
        assertThat(inv.challanIds()).containsExactly(dc.getId());
        assertThat(inv.totalValue()).isEqualByComparingTo("100");
        assertThat(jdbc.queryForObject("select count(*) from delivery_challan where so_id in (?,?)", Integer.class,
            paid.soId(), later.soId())).isEqualTo(2);
        assertThat(jdbc.queryForList("select so_no from sales_order where customer_id = ?", String.class, c))
            .hasSize(3).allMatch(n -> n.matches("SI#\\d{6}"));   // order first and day-end
    }
}
