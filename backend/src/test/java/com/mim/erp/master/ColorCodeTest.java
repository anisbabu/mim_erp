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

/** The colour code list and the code kept on a product, through the real HTTP and security chain. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class ColorCodeTest {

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
    void theListStartsWithTheAcrylicCodesAndANewCodeIsAddedOnce() {
        assertThat(jdbc.queryForObject("select count(*) from color_code", Integer.class)).isEqualTo(29);
        assertThat(call(HttpMethod.GET, "color-codes", null).getBody()).contains("2001", "2033").doesNotContain("AB-77");
        String first = call(HttpMethod.POST, "color-codes", Map.of("name", " ab-77 ")).getBody();
        assertThat(first).contains("AB-77");
        assertThat(call(HttpMethod.POST, "color-codes", Map.of("name", "AB-77")).getBody()).isEqualTo(first);
        assertThat(call(HttpMethod.GET, "color-codes", null).getBody()).contains("AB-77");
        assertThat(call(HttpMethod.POST, "color-codes", Map.of("name", " ")).getBody()).contains("Color Code is required");
        jdbc.update("delete from color_code where name = 'AB-77'");
    }

    @Test
    void aProductKeepsItsColorCodeWhenAddedAndWhenChanged() {
        Map<String, Object> p = new HashMap<>(Map.of("sku", "CC-1", "name", "18MM ACRYLIC 2001 PLY", "type", "BOARD", "unit", "PCS",
            "thicknessMm", 18, "color", "ACRYLIC", "colorCode", "2001"));
        assertThat(call(HttpMethod.POST, "products", p).getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(jdbc.queryForObject("select color_code from product where sku = 'CC-1'", String.class)).isEqualTo("2001");
        UUID id = jdbc.queryForObject("select id from product where sku = 'CC-1'", UUID.class);
        p.put("colorCode", "2002");
        assertThat(call(HttpMethod.PUT, "products/" + id, p).getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(jdbc.queryForObject("select color_code from product where sku = 'CC-1'", String.class)).isEqualTo("2002");
    }
}
