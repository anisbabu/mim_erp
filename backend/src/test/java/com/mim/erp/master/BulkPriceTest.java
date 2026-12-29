package com.mim.erp.master;

import com.mim.erp.auth.JwtService;
import com.mim.erp.auth.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** One selling price for many products, through the real HTTP and security chain. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class BulkPriceTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired UserService users;

    private UUID product(String price) {
        UUID id = UUID.randomUUID();
        BigDecimal p = price == null ? null : new BigDecimal(price);
        jdbc.update("insert into product (id, sku, name, type, thickness_mm, price_lower, price_upper) values (?,?,?, 'BOARD', 18, ?, ?)",
            id, "P" + id.toString().substring(0, 8), "WHITE", p, p);
        return id;
    }

    private static Map<String, Object> item(UUID id, String seen) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", id);
        m.put("oldLower", seen == null ? null : new BigDecimal(seen));
        m.put("oldUpper", seen == null ? null : new BigDecimal(seen));
        return m;
    }

    private ResponseEntity<String> post(String role, Object price, List<Map<String, Object>> items) {
        UUID shop = UUID.randomUUID();
        jdbc.update("insert into shop (id, code, name, primary_line) values (?,?,'Shop','BOARD')", shop, "S" + shop.toString().substring(0, 6));
        String token = jwt.issue(users.create("u" + UUID.randomUUID().toString().substring(0, 8), "secret1", role, "01700000000", role, Set.of(shop)));
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(token);
        h.setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> body = new HashMap<>();
        body.put("price", price);
        body.put("items", items);
        return http.exchange("/api/master/products/bulk-price", HttpMethod.POST, new HttpEntity<>(body, h), String.class);
    }

    @Test
    void listPriceIsSavedBesideTheSellingPriceAndABulkPriceKeepsIt() {
        UUID id = product("100");
        String token = jwt.issue(users.create("u" + UUID.randomUUID().toString().substring(0, 8), "secret1", "ADMIN", "01700000000", "ADMIN", Set.of()));
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(token);
        h.setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> body = new HashMap<>(Map.of("sku", "LP-1", "name", "WHITE", "type", "BOARD", "unit", "PCS", "thicknessMm", 18,
            "priceLower", 100, "priceUpper", 100, "listPrice", 125.5));
        assertThat(http.exchange("/api/master/products/" + id, HttpMethod.PUT, new HttpEntity<>(body, h), String.class).getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(post("ADMIN", 110, List.of(item(id, "100"))).getStatusCode().is2xxSuccessful()).isTrue();
        assertPrice(id, "110");
        assertThat(jdbc.queryForObject("select list_price from product where id = ?", BigDecimal.class, id)).isEqualByComparingTo("125.5");
        body.put("listPrice", -1);
        assertThat(http.exchange("/api/master/products/" + id, HttpMethod.PUT, new HttpEntity<>(body, h), String.class).getBody()).contains("List price cannot be negative");
    }

    private ResponseEntity<String> postList(Object price, Object list, List<Map<String, Object>> items) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(jwt.issue(users.create("u" + UUID.randomUUID().toString().substring(0, 8), "secret1", "ADMIN", "01700000000", "ADMIN", Set.of())));
        h.setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> body = new HashMap<>();
        body.put("price", price);
        body.put("listPrice", list);
        body.put("items", items);
        return http.exchange("/api/master/products/bulk-price", HttpMethod.POST, new HttpEntity<>(body, h), String.class);
    }

    private static Map<String, Object> item(UUID id, String seen, String seenList) {
        Map<String, Object> m = item(id, seen);
        m.put("oldList", seenList == null ? null : new BigDecimal(seenList));
        return m;
    }

    private BigDecimal listPrice(UUID id) {
        return jdbc.queryForObject("select list_price from product where id = ?", BigDecimal.class, id);
    }

    @Test
    void setsTheListPriceAloneOrWithTheSellingPrice() {
        UUID white = product("1100"), red = product(null);
        assertThat(postList(null, 1500, List.of(item(white, "1100", null), item(red, null, null))).getBody()).contains("\"updated\":2");
        assertPrice(white, "1100"); assertPrice(red, null);
        assertThat(listPrice(white)).isEqualByComparingTo("1500");
        assertThat(listPrice(red)).isEqualByComparingTo("1500");
        assertThat(history(white)).isZero();

        assertThat(postList(1200, 1600, List.of(item(white, "1100", "1500"))).getBody()).contains("\"updated\":1");
        assertPrice(white, "1200");
        assertThat(listPrice(white)).isEqualByComparingTo("1600");
        assertThat(history(white)).isEqualTo(1);

        // the screen still showed the old list price
        assertThat(postList(null, 1700, List.of(item(white, "1200", "1500"))).getStatusCode().value()).isEqualTo(422);
        for (Object bad : new Object[]{0, -5, null, new BigDecimal("12.345")})
            assertThat(postList(null, bad, List.of(item(white, "1200", "1600"))).getStatusCode().value()).as("list price " + bad).isEqualTo(422);
        assertThat(listPrice(white)).isEqualByComparingTo("1600");
    }

    private void assertPrice(UUID id, String price) {
        Map<String, Object> r = jdbc.queryForMap("select price_lower, price_upper from product where id = ?", id);
        for (Object v : r.values()) {
            if (price == null) assertThat(v).isNull();
            else assertThat((BigDecimal) v).isEqualByComparingTo(price);
        }
    }

    private int history(UUID id) {
        return jdbc.queryForObject("select count(*) from product_price_audit where product_id = ?", Integer.class, id);
    }

    @Test
    void setsThePriceOnListedProductsOnlyAndKeepsHistory() {
        UUID white = product(null), red = product("1100"), same = product("1200"), notListed = product("1500");
        ResponseEntity<String> r = post("ADMIN", 1200, List.of(item(white, null), item(red, "1100"), item(same, "1200")));
        assertThat(r.getStatusCode().value()).isEqualTo(200);
        assertThat(r.getBody()).contains("\"updated\":2");
        assertPrice(white, "1200"); assertPrice(red, "1200"); assertPrice(same, "1200"); assertPrice(notListed, "1500");
        assertThat(history(white)).isEqualTo(1);
        assertThat(history(red)).isEqualTo(1);
        assertThat(history(same)).isZero();
        assertThat(history(notListed)).isZero();
    }

    @Test
    void aPriceChangedMeanwhileStopsTheWholeSave() {
        UUID white = product(null), green = product("1300");   // the screen still showed green without a price
        assertThat(post("ADMIN", 1200, List.of(item(white, null), item(green, null))).getStatusCode().value()).isEqualTo(422);
        assertPrice(white, null); assertPrice(green, "1300");
        assertThat(history(white)).isZero();
    }

    @Test
    void refusesBadRequests() {
        UUID white = product(null);
        List<Map<String, Object>> one = List.of(item(white, null));
        for (Object bad : new Object[]{0, -5, null, new BigDecimal("12.345")})
            assertThat(post("ADMIN", bad, one).getStatusCode().value()).as("price " + bad).isEqualTo(422);
        assertThat(post("ADMIN", 1200, List.of()).getStatusCode().value()).isEqualTo(422);
        assertThat(post("ADMIN", 1200, List.of(item(white, null), item(white, null))).getStatusCode().value()).isEqualTo(422);
        assertThat(post("ADMIN", 1200, List.of(item(white, null), item(UUID.randomUUID(), null))).getStatusCode().value()).isEqualTo(422);
        assertPrice(white, null);
    }

    @Test
    void onlyAnAdminMayDoIt() {
        UUID white = product(null);
        for (String role : List.of("SALESPERSON", "MANAGER", "ACCOUNTANT"))
            assertThat(post(role, 1200, List.of(item(white, null))).getStatusCode().value()).as(role).isEqualTo(403);
        assertPrice(white, null);
    }
}
