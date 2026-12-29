package com.mim.erp.accounting;

import com.mim.erp.common.ApiException;
import com.mim.erp.common.DocLinkSigner;
import com.mim.erp.common.PdfKit;
import com.mim.erp.common.WhatsAppClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * WhatsApp notice of a customer receipt to three people: the customer, the salesperson and the owner.
 * With the Meta Cloud API set up the messages go out by themselves with the receipt PDF attached (approved
 * templates with a Document header); until then, or
 * when one fails, {@code waUrl} opens the staff member's own WhatsApp with the message typed in.
 * Runs after the receipt is saved, so a WhatsApp problem can never undo the receipt.
 */
@Service
public class ReceiptNoticeService {

    /** status: SENT (went out by itself) | READY (tap waUrl to send) | FAILED (error, waUrl still works) | NO_NUMBER | NO_PERSON (no salesperson set) */
    public record Notice(String role, String name, String mobile, String text, String waUrl, String status, String error) {}

    private final JdbcTemplate jdbc;
    private final BillService bills;
    private final LedgerService ledgers;
    private final WhatsAppClient whatsapp;
    private final DocLinkSigner signer;
    private final String publicBaseUrl;
    private final String customerEn, customerBn, staffEn, staffBn;

    public ReceiptNoticeService(JdbcTemplate jdbc, BillService bills, LedgerService ledgers, WhatsAppClient whatsapp,
                                DocLinkSigner signer, @Value("${mim.whatsapp.public-base-url}") String publicBaseUrl,
                                @Value("${mim.whatsapp.template-receipt-en}") String customerEn,
                                @Value("${mim.whatsapp.template-receipt-bn}") String customerBn,
                                @Value("${mim.whatsapp.template-receipt-staff-en}") String staffEn,
                                @Value("${mim.whatsapp.template-receipt-staff-bn}") String staffBn) {
        this.jdbc = jdbc; this.bills = bills; this.ledgers = ledgers; this.whatsapp = whatsapp;
        this.signer = signer; this.publicBaseUrl = DocLinkSigner.firstUrl(publicBaseUrl);
        this.customerEn = customerEn; this.customerBn = customerBn; this.staffEn = staffEn; this.staffBn = staffBn;
    }

    public List<Notice> send(UUID paymentId, boolean bn) {
        Map<String, Object> v = jdbc.queryForList("""
            select p.direction, p.party_type, p.party_id, p.voucher_no, p.amount, p.method, p.payment_date,
                   c.name, c.name_bn, c.mobile, e.name as sp_name, e.name_bn as sp_name_bn, e.mobile as sp_mobile,
                   (select je.id from journal_entry je where je.source_id = p.id and je.source_type = 'RECEIPT' limit 1) as journal_id
            from payment p
            left join customer c on c.id = p.party_id
            left join lateral (   -- the customer's own salesperson, else the nearest group above that has one; who has left is skipped
                with recursive up as (
                    select c.salesperson_id as sp, c.parent_id as parent, 0 as lvl
                    union all
                    select g.salesperson_id, g.parent_id, up.lvl + 1 from customer g join up on g.id = up.parent where up.lvl < 10
                )
                select e.name, e.name_bn, e.mobile from up join employee e on e.id = up.sp and e.active order by up.lvl limit 1
            ) e on true
            where p.id = ?
        """, paymentId).stream().findFirst().orElseThrow(() -> new ApiException("Voucher not found"));
        if (!"IN".equals(v.get("direction")) || !"CUSTOMER".equals(v.get("party_type")))
            throw new ApiException("Only a customer receipt has a WhatsApp notice");

        // who made the sale this money pays comes before the customer's usual salesperson, as on the printed receipt
        Map<String, Object> sp = Map.of();
        if (v.get("journal_id") != null) {
            Map<String, Object> s = bills.saleSalespersonOf((UUID) v.get("journal_id"));
            if (s != null && s.get("full_name") != null) sp = s;
        }
        boolean fromSale = !sp.isEmpty();
        String spName = fromSale ? name(bn, sp.get("full_name"), sp.get("full_name_bn")) : name(bn, v.get("sp_name"), v.get("sp_name_bn"));
        String spMobile = (String) (fromSale ? sp.get("mobile") : v.get("sp_mobile"));

        LocalDate date = ((java.sql.Date) v.get("payment_date")).toLocalDate();
        BigDecimal due = ledgers.customerBalanceAround((UUID) v.get("party_id"), paymentId, date, List.of("RECEIPT", "PAYMENT"))[1];
        String customer = name(bn, v.get("name"), v.get("name_bn"));
        String amount = money((BigDecimal) v.get("amount"));
        String method = "BANK".equals(v.get("method")) ? (bn ? "ব্যাংক" : "Bank") : (bn ? "নগদ" : "Cash");
        String no = (String) v.get("voucher_no"), day = PdfKit.date(date);
        String dueText = due.signum() < 0 ? money(due.negate()) + (bn ? " (অগ্রিম)" : " (advance)") : money(due);

        List<Notice> out = new ArrayList<>();
        // Meta fetches the PDF straight away: a short-lived link is enough
        String pdf = !whatsapp.configured() ? null
            : publicBaseUrl + "/public/wa/" + signer.sign("RECEIPT", paymentId, List.of(), bn ? "bn" : "en", Duration.ofMinutes(30));
        String file = "receipt-" + no.replaceAll("[^A-Za-z0-9]+", "-") + ".pdf";
        out.add(deliver(pdf, file, "CUSTOMER", customer, (String) v.get("mobile"), bn ? customerBn : customerEn, bn,
            List.of(customer, amount, method, no, day, dueText),
            bn ? "প্রিয় %s,\nআমরা আপনার %s টাকা পেয়েছি (%s)।\nরসিদ নং: %s\nতারিখ: %s\nএখন বাকি: %s টাকা\nধন্যবাদ।\nমিম এন্টারপ্রাইজ"
               : "Dear %s,\nWe have received Tk %s (%s) from you.\nReceipt no: %s\nDate: %s\nDue now: Tk %s\nThank you.\nMIM Enterprise"));
        String staffText = bn ? "%s,\nটাকা জমা হয়েছে।\nকাস্টমার: %s\nপরিমাণ: %s টাকা (%s)\nরসিদ নং: %s\nতারিখ: %s\nএখন বাকি: %s টাকা\nসেলসপারসন: %s\nমিম এন্টারপ্রাইজ"
                              : "Dear %s,\nPayment received.\nCustomer: %s\nAmount: Tk %s (%s)\nReceipt no: %s\nDate: %s\nDue now: Tk %s\nSalesperson: %s\nMIM Enterprise";
        String spShown = spName == null ? "-" : spName;
        List<Map<String, Object>> owners = jdbc.queryForList("""
                select name, name_bn, mobile from employee
                where active and (designation ilike '%owner%' or designation ilike '%proprietor%' or designation ilike 'managing director%')
                order by code
            """);
        // the owner is the salesperson too: one message, as the owner
        String spTo = WhatsAppClient.normalizeMobile(spMobile);
        boolean spIsOwner = spTo != null && owners.stream().anyMatch(o -> spTo.equals(WhatsAppClient.normalizeMobile((String) o.get("mobile"))));
        if (spName == null) out.add(new Notice("SALESPERSON", null, null, "", null, "NO_PERSON", null));
        else if (!spIsOwner) out.add(deliver(pdf, file, "SALESPERSON", spName, spMobile, bn ? staffBn : staffEn, bn,
                List.of(spName, customer, amount, method, no, day, dueText, spShown), staffText));
        for (Map<String, Object> o : owners) {
            String owner = name(bn, o.get("name"), o.get("name_bn"));
            out.add(deliver(pdf, file, "OWNER", owner, (String) o.get("mobile"), bn ? staffBn : staffEn, bn,
                List.of(owner, customer, amount, method, no, day, dueText, spShown), staffText));
        }
        return out;
    }

    private Notice deliver(String pdf, String file, String role, String name, String mobile, String template, boolean bn, List<String> params, String format) {
        String text = String.format(format, params.toArray());
        String to = WhatsAppClient.normalizeMobile(mobile);
        if (to == null) return new Notice(role, name, mobile, text, null, "NO_NUMBER", null);
        String url = "https://wa.me/" + to + "?text=" + URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
        if (!whatsapp.configured()) return new Notice(role, name, mobile, text, url, "READY", null);
        try {
            whatsapp.sendDocumentTemplate(to, template, bn ? "bn" : "en", pdf, file, params);
            return new Notice(role, name, mobile, text, url, "SENT", null);
        } catch (RuntimeException e) {
            return new Notice(role, name, mobile, text, url, "FAILED", e.getMessage());
        }
    }

    private static String name(boolean bn, Object en, Object bnName) {
        return bn && bnName instanceof String s && !s.isBlank() ? s : (String) en;
    }

    /** 1,25,000.00 -> Bangladeshi grouping, as people read money here. */
    static String money(BigDecimal n) {
        String[] p = n.setScale(2, RoundingMode.HALF_UP).toPlainString().split("\\.");
        String i = p[0];
        if (i.length() > 3) i = i.substring(0, i.length() - 3).replaceAll("(?<=\\d)(?=(\\d\\d)+$)", ",") + "," + i.substring(i.length() - 3);
        return i + ("00".equals(p[1]) ? "" : "." + p[1]);
    }
}
