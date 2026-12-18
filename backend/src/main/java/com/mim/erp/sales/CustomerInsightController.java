package com.mim.erp.sales;

import com.mim.erp.common.ApiException;
import com.mim.erp.common.DocLinkSigner;
import com.mim.erp.common.WhatsAppClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.*;

/** Customer page, top / quiet customers, and the customer's own link (sent on WhatsApp). */
@RestController
@RequestMapping("/api/sales/customers")
public class CustomerInsightController {
    /** How long a customer link works; sending a new one gives another 30 days. */
    static final Duration LINK_TTL = Duration.ofDays(30);

    private final CustomerInsightService insight;
    private final DocLinkSigner signer;
    private final JdbcTemplate jdbc;
    private final String publicBaseUrl;

    public CustomerInsightController(CustomerInsightService insight, DocLinkSigner signer, JdbcTemplate jdbc,
                                     @Value("${mim.whatsapp.public-base-url}") String publicBaseUrl) {
        this.insight = insight;
        this.signer = signer;
        this.jdbc = jdbc;
        this.publicBaseUrl = DocLinkSigner.firstUrl(publicBaseUrl);
    }

    @GetMapping("/{id}/overview")
    public Map<String, Object> overview(@PathVariable UUID id) { return insight.overview(id); }

    @GetMapping("/ranking")
    public Map<String, Object> ranking(@RequestParam(defaultValue = "30") int quietDays) {
        return insight.ranking(Math.max(7, Math.min(365, quietDays)));
    }

    /**
     * The customer's own page link: what they owe, goods still to take and their bills, no login needed.
     * waUrl opens WhatsApp on their number with the link typed in (null when the number is not a valid mobile).
     */
    @PostMapping("/{id}/link")
    public Map<String, Object> link(@PathVariable UUID id, @RequestParam(defaultValue = "en") String lang) {
        List<Map<String, Object>> cs = jdbc.queryForList("select name, name_bn, mobile from customer where id = ?", id);
        if (cs.isEmpty()) throw new ApiException("Customer not found");
        Map<String, Object> c = cs.get(0);
        boolean bn = "bn".equalsIgnoreCase(lang);
        String url = publicBaseUrl + "/c/" + signer.sign("CUST", id, List.of(), bn ? "bn" : "en", LINK_TTL);
        String to = WhatsAppClient.normalizeMobile((String) c.get("mobile"));
        String name = bn && c.get("name_bn") != null && !c.get("name_bn").toString().isBlank() ? (String) c.get("name_bn") : (String) c.get("name");
        String text = bn
            ? "প্রিয় " + name + ",\nআপনার হিসাব, বকেয়া ও নেওয়া বাকি মাল এখানে দেখুন:\n" + url + "\nলিংকটি ৩০ দিন কাজ করবে। ধন্যবাদ।"
            : "Dear " + name + ",\nSee your account, dues and goods still to collect here:\n" + url + "\nThe link works for 30 days. Thank you.";
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("url", url);
        out.put("sentTo", to);
        out.put("waUrl", to == null ? null : WhatsAppShareService.waLink(to, text));
        return out;
    }
}
