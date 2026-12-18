package com.mim.erp.sales;

import com.mim.erp.common.PdfKit;
import com.mim.erp.common.ApiException;
import com.mim.erp.common.DocLinkSigner;
import com.mim.erp.common.WhatsAppClient;
import com.mim.erp.master.Customer;
import com.mim.erp.master.CustomerRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * Backs the "Share" button on sales documents: instead of opening the OS share sheet, it sends the
 * PDF straight to the customer's WhatsApp through an approved Meta Business document template.
 * Requires mim.whatsapp.* to be configured (token, phone-id, template-doc-en/bn) and the template
 * approved in Meta Business Manager with a dynamic Document header.
 */
@Service
public class WhatsAppShareService {
    public enum DocKind { TOKEN, CHALLAN, INVOICE }

    /**
     * What happened to a share. waUrl null = sent automatically through the Meta Cloud API. waUrl set = no
     * Meta account yet: a wa.me link with the message and a secure PDF link typed in; the staff member's own
     * WhatsApp opens on it and they tap Send.
     */
    public record ShareResult(String sentTo, String waUrl, String pdfPath, String fileName, String text) {
        public ShareResult(String sentTo, String waUrl) { this(sentTo, waUrl, null, null, null); }
    }

    private final SalesOrderRepository orders;
    private final DeliveryChallanRepository challans;
    private final CustomerRepository customers;
    private final WhatsAppClient whatsapp;
    private final SalesService sales;
    private final DocLinkSigner signer;
    private final String publicBaseUrl;
    private final String templateEn;
    private final String templateBn;

    public WhatsAppShareService(SalesOrderRepository orders, DeliveryChallanRepository challans, CustomerRepository customers,
                                 WhatsAppClient whatsapp, SalesService sales, DocLinkSigner signer,
                                 @Value("${mim.whatsapp.public-base-url}") String publicBaseUrl,
                                 @Value("${mim.whatsapp.template-doc-en}") String templateEn,
                                 @Value("${mim.whatsapp.template-doc-bn}") String templateBn) {
        this.orders = orders;
        this.challans = challans;
        this.customers = customers;
        this.whatsapp = whatsapp;
        this.sales = sales;
        this.signer = signer;
        this.publicBaseUrl = DocLinkSigner.firstUrl(publicBaseUrl);
        this.templateEn = templateEn;
        this.templateBn = templateBn;
    }

    /** True when messages go out by themselves through the Meta Cloud API. */
    public boolean auto() { return whatsapp.configured(); }

    /** Share a sales-order document (dispatch token / challan / invoice). */
    public ShareResult shareOrderDoc(UUID soId, DocKind kind, List<UUID> dcIds, String lang, String toOverride) {
        SalesOrder so = orders.findById(soId).orElseThrow(() -> new ApiException("Sales order not found"));
        Customer cu = customers.findById(so.getCustomerId()).orElseThrow(() -> new ApiException("Customer not found"));
        String to = resolveTo(toOverride, so.getDeliveryMobile(), cu.getMobile());
        String kindToken = switch (kind) {
            case TOKEN -> "SO_TOKEN";
            case CHALLAN -> "SO_CHALLAN";
            case INVOICE -> "SO_INVOICE";
        };
        String label = switch (kind) {
            case TOKEN -> "Dispatch Token";
            case CHALLAN -> "Delivery Challan";
            case INVOICE -> "Invoice";
        };
        return send(cu, to, kindToken, soId, kind == DocKind.INVOICE ? List.of() : dcIds, lang, label, PdfKit.docNo(so.getSoNo()), switch (kind) {
            case TOKEN -> sales.orderTokenFileName(soId, dcIds);
            case CHALLAN -> sales.orderChallanFileName(soId, dcIds);
            case INVOICE -> sales.invoiceFileName(soId);
        });
    }

    /** Share a standalone delivery-challan PDF (challans list page — no sales-order context needed). */
    public ShareResult shareChallanDoc(UUID dcId, String lang, String toOverride) {
        DeliveryChallan dc = challans.findById(dcId).orElseThrow(() -> new ApiException("Challan not found"));
        Customer cu = customers.findById(dc.getCustomerId()).orElseThrow(() -> new ApiException("Customer not found"));
        String to = resolveTo(toOverride, null, cu.getMobile());
        return send(cu, to, "DC_CHALLAN", dcId, List.of(), lang, "Delivery Challan", PdfKit.docNo(dc.getDcNo()), sales.challanFileName(dcId));
    }

    private ShareResult send(Customer cu, String to, String kindToken, UUID id, List<UUID> dcIds, String lang, String label, String docNo, String filename) {
        boolean bn = "bn".equalsIgnoreCase(lang);
        String custName = bn && cu.getNameBn() != null && !cu.getNameBn().isBlank() ? cu.getNameBn() : cu.getName();
        if (whatsapp.configured()) {
            // Meta fetches the PDF straight away: a short-lived link is enough
            String url = publicBaseUrl + "/public/wa/" + signer.sign(kindToken, id, dcIds, lang, Duration.ofMinutes(30));
            whatsapp.sendDocumentTemplate(to, bn ? templateBn : templateEn, bn ? "bn" : "en", url, filename, List.of(custName, label, docNo));
            return new ShareResult(to, null);
        }
        // no Meta account: the customer opens the link from the chat, maybe days later
        String path = "/public/wa/" + signer.sign(kindToken, id, dcIds, lang, Duration.ofDays(30));
        String url = publicBaseUrl + path;
        String text = message(bn, custName, label, docNo, url);
        // pdfPath / fileName let the browser attach the PDF itself through the share sheet (WhatsApp, customer's chat)
        return new ShareResult(to, waLink(to, text), path, filename, text);
    }

    static String message(boolean bn, String custName, String label, String docNo, String url) {
        if (bn) {
            String l = switch (label) {
                case "Dispatch Token" -> "ডেলিভারি টোকেন";
                case "Delivery Challan" -> "ডেলিভারি চালান";
                case "Invoice" -> "ইনভয়েস";
                default -> label;
            };
            return "প্রিয় " + custName + ",\nআপনার " + l + " " + docNo + " এখানে:\n" + url + "\nধন্যবাদ।";
        }
        return "Dear " + custName + ",\nYour " + label + " " + docNo + " is here:\n" + url + "\nThank you.";
    }

    /** Click-to-chat link: opens WhatsApp (app or web) on this number with the text typed in. */
    static String waLink(String to, String text) {
        return "https://wa.me/" + to + "?text=" + java.net.URLEncoder.encode(text, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
    }

    private String resolveTo(String override, String deliveryMobile, String customerMobile) {
        String to = WhatsAppClient.normalizeMobile(override);
        if (to == null) to = WhatsAppClient.normalizeMobile(deliveryMobile);
        if (to == null) to = WhatsAppClient.normalizeMobile(customerMobile);
        if (to == null) throw new ApiException("No valid WhatsApp number on file for this customer");
        return to;
    }
}
