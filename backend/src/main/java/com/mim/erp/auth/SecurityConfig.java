package com.mim.erp.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

@Configuration
public class SecurityConfig {

    @Value("${mim.cors.allowed-origins}")
    private String[] origins;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, JwtAuthFilter jwtFilter) throws Exception {
        http
            .csrf(AbstractHttpConfigurer::disable)
            .cors(c -> c.configurationSource(corsSource()))
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a -> a
                .requestMatchers("/api/auth/login").permitAll()
                // Spring's own error forward: without this, any 5xx on an unauthenticated/anonymous
                // request re-dispatches to /error, which anyRequest().authenticated() then denies —
                // turning a real server error into a misleading 403 for the client
                .requestMatchers("/error").permitAll()
                // fetched by Meta's WhatsApp servers (no login session); the signed token is the access control
                .requestMatchers("/public/wa/**").permitAll()
                // the customer's own page, from the 30-day link sent on WhatsApp
                .requestMatchers(HttpMethod.GET, "/public/c/*").permitAll()
                // warehouse gate-pass QR: the public address only redirects to the logged-in /gate page
                .requestMatchers(HttpMethod.GET, "/public/dc/*").permitAll()
                // confirming a pickup at the gate is for warehouse staff only; seeing the token needs any login
                .requestMatchers(HttpMethod.POST, "/api/gate/*/collect").hasRole("INVENTORY")
                .requestMatchers(HttpMethod.GET, "/api/gate/*").authenticated()
                // change product before pickup: checked in the service — the salesperson, the person who entered the sale, an accounts officer of the shop, a manager or an admin
                .requestMatchers(HttpMethod.POST, "/api/gate/*/change").authenticated()
                // activity log — admin only, and read only (the controller has no write endpoint)
                .requestMatchers("/api/audit-log/**").hasRole("ADMIN")
                // user administration — reads open to any authenticated role (e.g. authoriser
                // pickers on sales screens), writes remain admin-only
                .requestMatchers(HttpMethod.GET, "/api/users/**").authenticated()
                .requestMatchers("/api/users/**").hasRole("ADMIN")
                // WhatsApp reminder switches + manual send
                .requestMatchers("/api/accounting/cheques/reminder-settings", "/api/accounting/cheques/*/remind")
                    .hasAnyRole("MANAGER", "ACCOUNTANT", "ADMIN")
                // employees / payroll master
                .requestMatchers("/api/hr/**").hasAnyRole("ADMIN", "ACCOUNTANT")
                // chart of accounts + financial year
                .requestMatchers(HttpMethod.GET, "/api/accounting/financial-year", "/api/accounting/financial-year/current")
                    .hasAnyRole("MANAGER", "ACCOUNTANT", "ADMIN")
                .requestMatchers("/api/accounting/financial-year/*/reopen").hasRole("ADMIN")
                // bank accounts: every module picks from the list; only Accountant / Admin add or change them
                .requestMatchers(HttpMethod.GET, "/api/accounting/banks").authenticated()
                .requestMatchers("/api/accounting/banks", "/api/accounting/banks/**").hasAnyRole("ACCOUNTANT", "ADMIN")
                .requestMatchers("/api/accounting/coa/**", "/api/accounting/financial-year/**",
                                 "/api/accounting/journal/**", "/api/accounting/fixed-assets/**", "/api/accounting/bank-recon/**")
                    .hasAnyRole("ADMIN", "ACCOUNTANT")
                // NID, TIN, security cheque and their pictures are not for every user
                .requestMatchers(HttpMethod.GET, "/api/master/customers/*/papers/**").hasAnyRole("ADMIN", "MANAGER", "ACCOUNTANT")
                // reads available to any authenticated user (master data, stock, account list)
                .requestMatchers(HttpMethod.GET, "/api/master/**", "/api/inventory/availability",
                        "/api/inventory/available", "/api/inventory/overview",
                        "/api/accounting/accounts").authenticated()
                // sales staff can add a customer from the sales screens
                .requestMatchers(HttpMethod.POST, "/api/master/customers").hasAnyRole("SALESPERSON", "ACCOUNTS_OFFICER", "MANAGER", "ADMIN")
                // an outside shop the officer buys from may not be in the supplier list yet
                .requestMatchers(HttpMethod.POST, "/api/master/suppliers").hasAnyRole("ACCOUNTS_OFFICER", "ADMIN")
                // master data writes — every method, not only POST: PUT and DELETE used to fall through
                // to "any authenticated user", so any role could edit or delete master records
                .requestMatchers("/api/master/**").hasRole("ADMIN")
                // direct purchase: stock and supplier bill in one save, without an order first
                .requestMatchers("/api/purchase/direct").hasRole("ADMIN")
                // purchasing
                .requestMatchers("/api/purchase/**").hasAnyRole("MANAGER", "ADMIN")
                // stock adjustments + variance report
                .requestMatchers("/api/inventory/adjustments/**").hasAnyRole("ACCOUNTS_OFFICER", "MANAGER", "INVENTORY", "ADMIN")
                .requestMatchers("/api/inventory/opening-import").hasRole("ADMIN")
                .requestMatchers("/api/inventory/price-variance").hasAnyRole("ACCOUNTS_OFFICER", "MANAGER", "ACCOUNTANT", "INVENTORY", "ADMIN")
                // store ledger shows cost prices
                .requestMatchers("/api/inventory/reports/store-ledger").hasAnyRole("ACCOUNTS_OFFICER", "MANAGER", "ACCOUNTANT", "INVENTORY", "ADMIN")
                // sales floor
                .requestMatchers(HttpMethod.POST, "/api/sales/returns").hasAnyRole("ACCOUNTS_OFFICER", "MANAGER", "ADMIN")
                // editing, cancelling or closing a sale (an accounts officer: own shops only, checked in the service)
                .requestMatchers(HttpMethod.PUT, "/api/sales/orders/*").hasAnyRole("ACCOUNTS_OFFICER", "MANAGER", "ADMIN")
                .requestMatchers(HttpMethod.POST, "/api/sales/orders/*/cancel", "/api/sales/orders/*/close").hasAnyRole("ACCOUNTS_OFFICER", "MANAGER", "ADMIN")
                // customer page and top / quiet customers: accounts follow dues too
                // sales profit shows cost prices: not for the sales floor
                .requestMatchers("/api/sales/reports/profit").hasAnyRole("MANAGER", "ACCOUNTANT", "ADMIN")
                // commission: rates set by manager / admin; report also for accounts (a salesperson sees only their own)
                .requestMatchers(HttpMethod.PUT, "/api/sales/reports/commission/rates").hasAnyRole("MANAGER", "ADMIN")
                .requestMatchers("/api/sales/reports/commission/rates").hasAnyRole("MANAGER", "ACCOUNTANT", "ADMIN")
                .requestMatchers("/api/sales/reports/commission/**", "/api/sales/reports/commission")
                    .hasAnyRole("SALESPERSON", "ACCOUNTS_OFFICER", "MANAGER", "ACCOUNTANT", "ADMIN")
                .requestMatchers("/api/sales/customers/**").hasAnyRole("SALESPERSON", "ACCOUNTS_OFFICER", "MANAGER", "ACCOUNTANT", "ADMIN")
                .requestMatchers("/api/sales/**").hasAnyRole("SALESPERSON", "ACCOUNTS_OFFICER", "MANAGER", "ADMIN")
                .requestMatchers(HttpMethod.PUT, "/api/accounting/tax-settings").hasAnyRole("ACCOUNTANT", "ADMIN")
                .requestMatchers("/api/accounting/bills/rebuild").hasRole("ADMIN")
                // maker-checker: only a manager / admin releases a queued voucher; only an admin sets the limit
                .requestMatchers(HttpMethod.POST, "/api/accounting/approvals/*/approve", "/api/accounting/approvals/*/reject")
                    .hasAnyRole("MANAGER", "ADMIN")
                .requestMatchers(HttpMethod.PUT, "/api/accounting/approval-settings").hasRole("ADMIN")
                .requestMatchers("/api/accounting/reclassify-sales").hasRole("ADMIN")
                .requestMatchers("/api/accounting/opening-bills", "/api/accounting/opening-bills/**").hasAnyRole("ACCOUNTANT", "ADMIN")
                .requestMatchers(HttpMethod.POST, "/api/accounting/contra", "/api/accounting/bills/match",
                    "/api/accounting/bills/*/unmatch").hasAnyRole("ACCOUNTANT", "ADMIN")
                // cash movements
                // an accounts officer takes customer receipts only: CashController and PartyController refuse the supplier side
                .requestMatchers("/api/accounting/payments", "/api/accounting/payments/*/whatsapp")
                    .hasAnyRole("ACCOUNTS_OFFICER", "ACCOUNTANT", "ADMIN")
                // shop cash: an accounts officer works with their own shops only (checked in ShopCashService)
                .requestMatchers(HttpMethod.GET, "/api/shop-cash/shops").hasAnyRole("ACCOUNTS_OFFICER", "ACCOUNTANT", "MANAGER", "ADMIN")
                .requestMatchers("/api/shop-cash", "/api/shop-cash/**").hasAnyRole("ACCOUNTS_OFFICER", "ACCOUNTANT", "ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/accounting/payments/*/pdf", "/api/accounting/payments/*/image",
                    "/api/accounting/parties/*/*/open-items")
                    .hasAnyRole("ACCOUNTS_OFFICER", "ACCOUNTANT", "MANAGER", "ADMIN")
                // the other accounting an accounts officer sees: sales register, sales ledger, customer invoices, dues by customer group
                .requestMatchers(HttpMethod.GET, "/api/accounting/reports/sales-register", "/api/accounting/reports/sales-register/pdf",
                    "/api/accounting/reports/sales-ledger", "/api/accounting/reports/sales-ledger/pdf",
                    "/api/accounting/reports/cash-book", "/api/accounting/reports/cash-book/pdf",   // shop cash: own shops, checked in the controller
                    "/api/accounting/customer-invoices", "/api/accounting/customer-invoices/group-outstanding")
                    .hasAnyRole("ACCOUNTS_OFFICER", "ACCOUNTANT", "MANAGER", "ADMIN")
                // financial statements
                .requestMatchers("/api/accounting/**").hasAnyRole("ACCOUNTANT", "MANAGER", "ADMIN")
                .anyRequest().authenticated())
            .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(); }

    private CorsConfigurationSource corsSource() {
        CorsConfiguration cfg = new CorsConfiguration();
        cfg.setAllowedOrigins(Arrays.asList(origins));
        cfg.setAllowedMethods(List.of("GET","POST","PUT","PATCH","DELETE","OPTIONS"));
        cfg.setAllowedHeaders(List.of("Authorization","Content-Type"));
        UrlBasedCorsConfigurationSource src = new UrlBasedCorsConfigurationSource();
        src.registerCorsConfiguration("/api/**", cfg);
        return src;
    }
}
