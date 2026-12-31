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

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/** Saving a shop with all its contact details, through the real HTTP and security chain. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class ShopTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired UserService users;

    private ResponseEntity<String> call(HttpMethod method, String path, Object body) {
        String token = jwt.issue(users.create("u" + UUID.randomUUID().toString().substring(0, 8), "secret1", "ADMIN", "01700000000", "ADMIN", Set.of()));
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(token);
        h.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange("/api/master/" + path, method, new HttpEntity<>(body, h), String.class);
    }

    @Test
    void aShopKeepsItsContactDetailsAndAWrongOneIsExplained() {
        String phones = "01332-553761, 01332-553762, 01919-630952, 01716-630952";
        Map<String, Object> shop = new HashMap<>(Map.of("code", "SHOPT", "name", "TEST SHOP", "primaryLine", "BOARD",
            "monthlyTarget", 0, "pettyCashFloat", 0));
        assertThat(call(HttpMethod.POST, "shops", shop).getStatusCode().is2xxSuccessful()).isTrue();
        UUID id = jdbc.queryForObject("select id from shop where code = 'SHOPT'", UUID.class);
        String ledger = "select a.name from shop s join account a on a.id = s.cash_account_id where s.id = ?";
        assertThat(jdbc.queryForObject(ledger, String.class, id)).isEqualTo("Shop Cash - TEST SHOP");   // every shop has its own cash
        shop.put("name", "TEST SHOP TWO");
        shop.put("mobile", phones);
        shop.put("location", "1 No. City Corporation Market, Shop No. 42/43 (GF) Karwan Bazar, Dhaka-1215");
        shop.put("email", "shop@example.com");
        shop.put("website", "www.example.com");
        assertThat(call(HttpMethod.PUT, "shops/" + id, shop).getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(jdbc.queryForObject("select mobile from shop where id = ?", String.class, id)).isEqualTo(phones);
        assertThat(jdbc.queryForObject(ledger, String.class, id)).isEqualTo("Shop Cash - TEST SHOP TWO");
        assertThat(jdbc.queryForMap("select email, website from shop where id = ?", id))
            .containsEntry("email", "shop@example.com").containsEntry("website", "www.example.com");

        shop.put("mobile", "0".repeat(121));
        ResponseEntity<String> refused = call(HttpMethod.PUT, "shops/" + id, shop);
        assertThat(refused.getStatusCode().is4xxClientError()).isTrue();
        assertThat(refused.getBody()).contains("Mobile is too long (max 120 characters)");
        assertThat(jdbc.queryForObject("select mobile from shop where id = ?", String.class, id)).isEqualTo(phones);

        shop.put("mobile", phones);
        shop.put("email", "shop.example.com");
        assertThat(call(HttpMethod.PUT, "shops/" + id, shop).getBody()).contains("Email is not correct");
    }
}
