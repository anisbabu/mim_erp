package com.mim.erp.accounting;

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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A customer receipt makes one WhatsApp message each for the customer, the salesperson and the owner. */
@SpringBootTest(properties = {"mim.whatsapp.token=", "mim.whatsapp.phone-id="})   // never sends for real
@Testcontainers
class ReceiptNoticeTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired CashService cash;
    @Autowired ReceiptNoticeService notices;
    @Autowired JdbcTemplate jdbc;
    private UUID anis;

    @BeforeEach
    void setUp() {
        LocalDate d = LocalDate.now();
        int y = d.getMonthValue() >= 7 ? d.getYear() : d.getYear() - 1;
        jdbc.update("update financial_year set is_current = false");
        jdbc.update("insert into financial_year (name, start_date, end_date, is_current) values (?,?,?,true) "
            + "on conflict (name) do update set is_current = true", y + "-" + (y + 1), LocalDate.of(y, 7, 1), LocalDate.of(y + 1, 6, 30));
        jdbc.update("update employee set active = false");
        employee("Ashik Mahmud Faruk", "Managing Director", "01711-000001");
        anis = employee("Anis", "Manager (Sales)", "01711000002");
    }

    private UUID employee(String name, String designation, String mobile) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into employee (id, code, name, designation, mobile, active) values (?,?,?,?,?,true)",
            id, "E" + id.toString().substring(0, 8), name, designation, mobile);
        return id;
    }

    private UUID customer(String mobile, UUID salesperson) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into customer (id, code, name, type, mobile, credit_days, credit_limit, salesperson_id) values (?,?,'Uzzal','PARTY',?,0,0,?)",
            id, "C" + id.toString().substring(0, 8), mobile, salesperson);
        return id;
    }

    private UUID receive(UUID customer, String amount) {
        return cash.record("IN", "CUSTOMER", customer, new BigDecimal(amount), "CASH", null, (String) null, null).getId();
    }

    @Test
    void customerSalespersonAndOwnerEachGetTheirMessage() {
        List<ReceiptNoticeService.Notice> l = notices.send(receive(customer("01711000003", anis), "125000"), false);
        assertThat(l).extracting(ReceiptNoticeService.Notice::role).containsExactly("CUSTOMER", "SALESPERSON", "OWNER");
        assertThat(l).allMatch(n -> n.status().equals("READY"));
        assertThat(l.get(0).waUrl()).startsWith("https://wa.me/8801711000003?text=Dear%20Uzzal");
        assertThat(l.get(0).text()).contains("Tk 1,25,000 (Cash)", "Due now: Tk 1,25,000 (advance)");
        assertThat(l.get(1).waUrl()).startsWith("https://wa.me/8801711000002?");
        assertThat(l.get(2).waUrl()).startsWith("https://wa.me/8801711000001?");
        assertThat(l.get(2).text()).contains("Dear Ashik Mahmud Faruk", "Customer: Uzzal", "Salesperson: Anis");
    }

    @Test
    void missingNumberOrSalespersonDoesNotStopTheOthers() {
        List<ReceiptNoticeService.Notice> l = notices.send(receive(customer(null, null), "500.50"), true);
        assertThat(l).extracting(ReceiptNoticeService.Notice::status).containsExactly("NO_NUMBER", "NO_PERSON", "READY");
        assertThat(l.get(2).role()).isEqualTo("OWNER");
        assertThat(l.get(2).text()).contains("500.50 টাকা (নগদ)");
    }

    @Test
    void salespersonComesFromTheNearestGroupThatHasAnActiveOne() {
        UUID left = employee("Mamun", "Sales", "01711000009");
        jdbc.update("update employee set active = false where id = ?", left);
        UUID top = customer(null, anis), middle = customer(null, left), shop = customer("01711000003", null);
        jdbc.update("update customer set parent_id = ? where id = ?", top, middle);
        jdbc.update("update customer set parent_id = ? where id = ?", middle, shop);
        List<ReceiptNoticeService.Notice> l = notices.send(receive(shop, "100"), false);
        assertThat(l).extracting(ReceiptNoticeService.Notice::name).containsExactly("Uzzal", "Anis", "Ashik Mahmud Faruk");

        UUID rony = employee("Rony", "Sales", "01711000008");
        jdbc.update("update customer set salesperson_id = ? where id = ?", rony, shop);
        assertThat(notices.send(receive(shop, "100"), false).get(1).name()).isEqualTo("Rony");
    }

    @Test
    void ownerWhoIsAlsoTheSalespersonGetsOneMessage() {
        UUID faruk = jdbc.queryForObject("select id from employee where active and designation = 'Managing Director'", UUID.class);
        List<ReceiptNoticeService.Notice> l = notices.send(receive(customer("01711000003", faruk), "100"), false);
        assertThat(l).extracting(ReceiptNoticeService.Notice::role).containsExactly("CUSTOMER", "OWNER");
        assertThat(l.get(1).text()).contains("Salesperson: Ashik Mahmud Faruk");
    }

    @Test
    void receiptPictureIsDrawnInBothLanguages() throws Exception {
        UUID id = receive(customer("01711000003", anis), "5000");
        for (boolean bn : new boolean[]{false, true}) {
            var img = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(cash.voucherImage(id, bn)));
            assertThat(img.getWidth()).isGreaterThan(1500);
            java.util.Set<Integer> colours = new java.util.HashSet<>();
            for (int x = 0; x < img.getWidth(); x += 5) for (int y = 0; y < img.getHeight(); y += 5) colours.add(img.getRGB(x, y));
            assertThat(colours.size()).isGreaterThan(20);
        }
    }

    @Test
    void onlyCustomerReceiptsHaveANotice() {
        assertThatThrownBy(() -> notices.send(UUID.randomUUID(), false)).isInstanceOf(ApiException.class);
    }

    @Test
    void moneyIsGroupedTheBangladeshiWay() {
        assertThat(List.of("999", "1000", "100000", "12345678.5").stream().map(s -> ReceiptNoticeService.money(new BigDecimal(s))))
            .containsExactly("999", "1,000", "1,00,000", "1,23,45,678.50");
    }
}
