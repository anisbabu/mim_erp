package com.mim.erp.accounting;

import com.mim.erp.accounting.OpeningBillService.Form;
import com.mim.erp.accounting.OpeningBillService.Receipt;
import com.mim.erp.common.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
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

/** Old software's bills under the opening balance, and customer money set against the bill numbers picked. */
@SpringBootTest
@Testcontainers
class OpeningBillTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired OpeningBillService old;
    @Autowired BillService bills;
    @Autowired CashService cash;
    @Autowired LedgerService ledgers;
    @Autowired FinancialYearService years;
    @Autowired BillWiseReportService report;
    @Autowired JdbcTemplate jdbc;

    private static final LocalDate TODAY = LocalDate.now(), START = TODAY.minusDays(5);
    private UUID year, customer;

    @BeforeEach
    void aCustomerWhoOwes100() {
        jdbc.update("update financial_year set is_current = false");
        jdbc.update("insert into financial_year (name, start_date, end_date, is_current) values ('OB', ?, ?, true) on conflict (name) do update set is_current = true", START, TODAY.plusDays(300));
        year = jdbc.queryForObject("select id from financial_year where name = 'OB'", UUID.class);
        customer = UUID.randomUUID();
        jdbc.update("insert into customer (id, code, name, type) values (?,?,'Old party','PARTY')", customer, "T" + customer.toString().substring(0, 8));
        opening("100");
    }
    private void opening(String debit) { years.setOpening(year, account(), bd(debit), BigDecimal.ZERO); }
    private UUID account() { return ledgers.customerLedger(customer).getId(); }
    private static BigDecimal bd(String s) { return new BigDecimal(s); }
    private static Form bill(String no, int daysBefore, String amount, Receipt... got) { return new Form(no, "REF-" + no, START.minusDays(daysBefore), null, bd(amount), List.of(got)); }

    /** "SI#1 60, OPENING 40": open bills, oldest first. */
    @SuppressWarnings("unchecked")
    private String open() {
        return String.join(", ", ((List<Map<String, Object>>) bills.openItems("CUSTOMER", customer).get("bills")).stream().map(b -> b.get("docNo") + " " + ((BigDecimal) b.get("open")).stripTrailingZeros().toPlainString()).toList());
    }
    @SuppressWarnings("unchecked")
    private UUID item(String no) { return ((List<Map<String, Object>>) bills.openItems("CUSTOMER", customer).get("bills")).stream().filter(b -> no.equals(b.get("docNo"))).map(b -> (UUID) b.get("id")).findFirst().orElseThrow(); }
    private BigDecimal due() { return (BigDecimal) bills.openItems("CUSTOMER", customer).get("balance"); }
    private Payment receive(String amount, boolean onAccount, BillService.Alloc... picks) {
        return cash.receipt(new CashService.VoucherRequest("IN", "CUSTOMER", customer, TODAY, bd(amount), null, "CASH", null, null, null, null, null, List.of(picks), null, null), null, onAccount);
    }
    private BillService.Alloc on(String no, String amount) { return new BillService.Alloc(item(no), bd(amount)); }

    @Test
    void oldBillsArePartOfTheOpeningBalance() {
        assertThat(open()).isEqualTo("OPENING 100");
        UUID first = old.add(customer, bill("SI#1", 400, "80", new Receipt("RV#9", START.minusDays(30), bd("20"))));
        old.add(customer, bill("SI#2", 10, "30"));
        assertThat(open()).isEqualTo("SI#1 60, SI#2 30, OPENING 10");
        assertThat(due()).isEqualByComparingTo("100");
        assertThatThrownBy(() -> old.add(customer, bill("SI#3", 5, "10.01"))).isInstanceOf(ApiException.class).hasMessageContaining("more than the opening balance");
        assertThatThrownBy(() -> old.add(customer, bill("si#2", 5, "1"))).hasMessageContaining("already entered");
        assertThatThrownBy(() -> old.add(customer, bill("SI#4", 0, "1"))).hasMessageContaining("before");
        assertThatThrownBy(() -> opening("89")).hasMessageContaining("more than the opening balance");
        assertThat(open()).isEqualTo("SI#1 60, SI#2 30, OPENING 10");
        old.remove(first);
        assertThat(open()).isEqualTo("SI#2 30, OPENING 70");
        old.add(customer, bill("SI#5", 3, "70"));
        assertThat(open()).isEqualTo("SI#2 30, SI#5 70");
        opening("120");
        assertThat(open()).isEqualTo("SI#2 30, SI#5 70, OPENING 20");
        assertThat(old.parties()).filteredOn(p -> customer.equals(p.get("party_id"))).singleElement().satisfies(p -> assertThat((BigDecimal) p.get("rest")).isEqualByComparingTo("20"));
    }

    @Test
    void moneyGoesOnlyAgainstTheBillThatWasPicked() {
        old.add(customer, bill("SI#1", 20, "60"));
        UUID second = old.add(customer, bill("SI#2", 10, "30"));
        assertThatThrownBy(() -> receive("30", false)).hasMessageContaining("Choose the bill number");
        assertThatThrownBy(() -> receive("30", false, on("SI#2", "20"))).hasMessageContaining("10 is not set against a bill");
        assertThatThrownBy(() -> receive("40", false, on("SI#2", "40"))).hasMessageContaining("has only");
        assertThat(jdbc.queryForObject("select count(*) from payment where party_id = ?", Integer.class, customer)).isZero();

        receive("25", false, on("SI#2", "25"));
        assertThat(open()).isEqualTo("SI#1 60, SI#2 5, OPENING 10");
        bills.syncOpenings(); assertThat(open()).isEqualTo("SI#1 60, SI#2 5, OPENING 10");
        bills.rebuild(); assertThat(open()).isEqualTo("SI#1 60, SI#2 5, OPENING 10");

        assertThatThrownBy(() -> old.remove(second)).hasMessageContaining("already received");
        assertThatThrownBy(() -> old.change(second, bill("SI#2", 10, "24"))).hasMessageContaining("cannot be less");
        old.change(second, bill("SI#2A", 10, "28"));
        assertThat(open()).isEqualTo("SI#1 60, SI#2A 3, OPENING 12");

        receive("7", true);      // advance: no bill is touched
        assertThat(open()).isEqualTo("SI#1 60, SI#2A 3, OPENING 12");
        assertThat(due()).isEqualByComparingTo("68");
        receive("75", false, on("SI#1", "60"), on("SI#2A", "3"), on("OPENING", "12"));
        assertThat(open()).isEmpty();
        receive("5", false);     // nothing is open: an advance without asking
        assertThat(due()).isEqualByComparingTo("-12");
    }

    @Test
    void anOpeningThatWasPaidInPartCanStillGetItsBills() {
        cash.voucher(new CashService.VoucherRequest("IN", "CUSTOMER", customer, TODAY, bd("50"), null, "CASH", null, null, null, null, null, null, null, null));
        assertThat(open()).isEqualTo("OPENING 50");
        old.load(List.of(new OpeningBillService.ImportLine(code(), bill("A", 20, "30")), new OpeningBillService.ImportLine(code(), bill("B", 10, "65"))));
        assertThat(open()).isEqualTo("B 45, OPENING 5");      // the oldest bill takes it first
        assertThat(due()).isEqualByComparingTo("50");
    }
    private String code() { return jdbc.queryForObject("select code from customer where id = ?", String.class, customer); }

    @Test
    @SuppressWarnings("unchecked")
    void theReportShowsWhatTheOldSoftwareHadReceived() {
        old.add(customer, bill("SI#1", 20, "90", new Receipt("RV#1", START.minusDays(3), bd("20")), new Receipt(null, null, bd("10"))));
        receive("15", false, on("SI#1", "15"));
        Map<String, Object> r = report.billWise("CUSTOMER", TODAY, customer, null);
        Map<String, Object> party = BillWiseReportService.partiesOf(((List<Map<String, Object>>) r.get("groups")).get(0)).get(0), b = ((List<Map<String, Object>>) party.get("bills")).get(0);
        assertThat(b.get("docNo")).isEqualTo("SI#1"); assertThat(b.get("ref")).isEqualTo("REF-SI#1");
        assertThat((BigDecimal) b.get("amount")).isEqualByComparingTo("90"); assertThat((BigDecimal) b.get("balance")).isEqualByComparingTo("45");
        assertThat((List<?>) b.get("payments")).hasSize(3);
        assertThat((BigDecimal) r.get("billed")).isEqualByComparingTo("130"); assertThat((BigDecimal) r.get("paid")).isEqualByComparingTo("45");
        assertThat((BigDecimal) r.get("balance")).isEqualByComparingTo(due());
        for (boolean bn : new boolean[]{false, true}) assertThat(StatementPdf.billWise(r, bn)).startsWith("%PDF".getBytes());
    }
}
