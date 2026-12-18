package com.mim.erp.sales;

import com.mim.erp.common.ApiException;
import com.mim.erp.common.DocLinkSigner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.LocalDate;
import java.util.*;

/**
 * The customer's own page, opened from the link sent on WhatsApp: no login (permitAll in SecurityConfig),
 * the signed 30-day token is the only access control. Shows only what the customer may see about themselves:
 * what they owe, goods still to collect, cheques waiting, and their recent bills as PDF links.
 */
@RestController
@RequestMapping("/public/c")
public class PublicCustomerController {
    private final DocLinkSigner signer;
    private final CustomerInsightService insight;
    private final JdbcTemplate jdbc;

    public PublicCustomerController(DocLinkSigner signer, CustomerInsightService insight, JdbcTemplate jdbc) {
        this.signer = signer;
        this.insight = insight;
        this.jdbc = jdbc;
    }

    @GetMapping("/{token}")
    public Map<String, Object> view(@PathVariable String token) {
        DocLinkSigner.Payload p = signer.verify(token);
        if (!"CUST".equals(p.kind())) throw new ApiException("Invalid link");
        UUID id = p.id();
        Map<String, Object> full = insight.overview(id);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("lang", p.lang());
        out.put("name", full.get("name")); out.put("nameBn", full.get("name_bn")); out.put("code", full.get("code"));
        out.put("salesperson", full.get("salesperson")); out.put("salespersonBn", full.get("salesperson_bn"));
        out.put("salespersonMobile", full.get("salesperson_mobile"));
        out.put("owes", full.get("owes")); out.put("advance", full.get("advance"));
        out.put("aging", full.get("aging")); out.put("overdueSince", full.get("overdueSince"));
        out.put("waiting", stripIds(full.get("waiting")));
        out.put("cheques", full.get("cheques"));
        out.put("asOf", LocalDate.now().toString());

        List<Map<String, Object>> shop = jdbc.queryForList("""
            select s.name from sales_order so join shop s on s.id = so.shop_id
            where so.customer_id = ? order by so.order_date desc, so.created_at desc limit 1
        """, id);
        out.put("shop", shop.isEmpty() ? null : shop.get(0).get("name"));

        // their recent bills, each with its own signed PDF link
        List<Map<String, Object>> bills = new ArrayList<>();
        for (Map<String, Object> b : jdbc.queryForList("""
                select ci.so_id, ci.so_no, min(ci.doc_date) as doc_date, sum(ci.amount) as amount, sum(ci.open_amount) as open_amount
                from customer_invoice ci
                where ci.customer_id = ? and ci.source_type <> 'OPENING' and ci.so_id is not null
                group by ci.so_id, ci.so_no order by min(ci.doc_date) desc, ci.so_no desc limit 12
            """, id)) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("no", com.mim.erp.common.PdfKit.docNo((String) b.get("so_no")));
            r.put("date", String.valueOf(b.get("doc_date")));
            r.put("amount", b.get("amount")); r.put("open", b.get("open_amount"));
            r.put("pdf", "/public/wa/" + signer.sign("SO_INVOICE", (UUID) b.get("so_id"), List.of(), p.lang(), Duration.ofDays(30)));
            bills.add(r);
        }
        out.put("bills", bills);
        return out;
    }

    /** Goods still to collect, without internal ids. */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> stripIds(Object rows) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : (List<Map<String, Object>>) rows) {
            Map<String, Object> m = new LinkedHashMap<>(r);
            m.remove("so_id");
            m.put("so_no", com.mim.erp.common.PdfKit.docNo((String) r.get("so_no")));
            out.add(m);
        }
        return out;
    }
}
