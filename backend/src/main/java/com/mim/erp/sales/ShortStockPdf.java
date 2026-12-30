package com.mim.erp.sales;

import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import com.mim.erp.common.ApiException;
import com.mim.erp.common.PdfKit;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;

/**
 * Insufficient stock on A4 landscape: the totals, then what to order from each supplier, then the customers who
 * are waiting (oldest first) so they get their goods on time.
 */
final class ShortStockPdf {

    private static final Color RULE = new Color(200, 205, 212), RED = new Color(0xB3, 0x26, 0x1E), GREY = new Color(90, 90, 90);
    private static final int L = Element.ALIGN_LEFT, R = Element.ALIGN_RIGHT, C = Element.ALIGN_CENTER;

    private final PdfKit k;
    private final boolean bn;

    private ShortStockPdf(PdfKit k, boolean bn) { this.k = k; this.bn = bn; }

    private String tr(String en, String bangla) { return bn ? bangla : en; }

    private static String money(Object o) {
        NumberFormat f = NumberFormat.getNumberInstance(new Locale("en", "IN"));
        f.setMinimumFractionDigits(2); f.setMaximumFractionDigits(2);
        return f.format(o);
    }

    private String qty(Object o, Object unit) { return k.qty((BigDecimal) o, (String) unit); }

    private void cell(PdfPTable t, String text, boolean bold, Color ink, Color fill, int align, float width, int span) {
        PdfPCell c = k.cell(text == null ? "" : text, bold, false, 8.5f, ink, align, width, 3.5f);
        c.setColspan(span);
        c.setVerticalAlignment(Element.ALIGN_MIDDLE);
        c.setBorderColor(RULE);
        c.setBorderWidth(0.5f);
        if (fill != null) c.setBackgroundColor(fill);
        t.addCell(c);
    }

    private PdfPTable table(float[] ratio, String[] heads, int[] align) {
        PdfPTable t = new PdfPTable(ratio);
        t.setWidthPercentage(100);
        t.setHeaderRows(1);
        t.setSpacingAfter(12);
        float[] w = k.cols(ratio);
        for (int i = 0; i < heads.length; i++) cell(t, heads[i], true, PdfKit.INK, PdfKit.TINT, align[i], w[i], 1);
        return t;
    }

    @SuppressWarnings("unchecked")
    static byte[] render(Map<String, Object> rep, boolean bn) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Document doc = new Document(PageSize.A4.rotate(), 30, 30, 28, 34);
            PdfWriter writer = PdfWriter.getInstance(doc, out);
            writer.setPageEvent(new PageNo());
            doc.open();
            ShortStockPdf p = new ShortStockPdf(new PdfKit(bn, doc, writer), bn);
            p.head(doc, rep);
            List<Map<String, Object>> products = (List<Map<String, Object>>) rep.get("products");
            if (products.isEmpty())
                doc.add(p.k.para(p.tr("No order is short of stock.", "কোনো অর্ডারে স্টক কম নেই।"), false, false, 10, Color.BLACK, C, 10, 0));
            else {
                p.toOrder(doc, products);
                p.waiting(doc, (List<Map<String, Object>>) rep.get("lines"));
            }
            doc.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new ApiException("Could not make the PDF: " + e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private void head(Document doc, Map<String, Object> rep) throws DocumentException {
        doc.add(k.para(tr("MIM Enterprise", "মিম এন্টারপ্রাইজ"), true, false, 14, Color.BLACK, C, 0, 2));
        doc.add(k.para(tr("Insufficient stock - goods to order", "স্টক কম - যে মাল অর্ডার করতে হবে"), true, false, 12, PdfKit.INK, C, 0, 2));
        doc.add(k.para(PdfKit.date(LocalDate.now()), false, false, 9.5f, GREY, C, 0, 8));

        StringJoiner units = new StringJoiner(", ");
        ((Map<String, BigDecimal>) rep.get("shortByUnit")).forEach((u, q) -> units.add(qty(q, u)));
        String[][] box = {
            {tr("Insufficient products", "স্টক কম এমন পণ্য"), String.valueOf(rep.get("productCount"))},
            {tr("Total short", "মোট কম"), units.length() == 0 ? "0" : units.toString()},
            {tr("Still to order (products)", "অর্ডার করা বাকি (পণ্য)"), String.valueOf(rep.get("toOrderCount"))},
            {tr("Orders waiting", "অপেক্ষায় থাকা অর্ডার"), String.valueOf(rep.get("orderCount"))},
            {tr("Customers waiting", "অপেক্ষায় থাকা গ্রাহক"), String.valueOf(rep.get("customerCount"))},
            {tr("Sale value waiting", "আটকে থাকা বিক্রয়মূল্য"), money(rep.get("value"))},
        };
        float[] ratio = {1, 1.3f, 1, 1, 1, 1.1f};
        float[] w = k.cols(ratio);
        PdfPTable t = new PdfPTable(ratio);
        t.setWidthPercentage(100);
        t.setSpacingAfter(12);
        for (int i = 0; i < box.length; i++) cell(t, box[i][0], false, GREY, PdfKit.TINT, C, w[i], 1);
        for (int i = 0; i < box.length; i++) {
            PdfPCell c = k.cell(box[i][1], true, false, 12, i < 2 ? RED : Color.BLACK, C, w[i], 5);
            c.setVerticalAlignment(Element.ALIGN_MIDDLE);
            c.setBorderColor(RULE); c.setBorderWidth(0.5f);
            t.addCell(c);
        }
        doc.add(t);
    }

    /** One block per supplier, so each block is one phone call; the supplier whose goods are waited for longest comes first. */
    private void toOrder(Document doc, List<Map<String, Object>> products) throws DocumentException {
        doc.add(k.para(tr("1. What to order, by supplier", "১. কী অর্ডার করতে হবে (সরবরাহকারী অনুযায়ী)"), true, false, 10.5f, PdfKit.INK, L, 0, 5));
        float[] ratio = {0.35f, 3.6f, 1, 1, 1, 1.1f, 0.7f, 0.9f, 1.3f};
        float[] w = k.cols(ratio);
        PdfPTable t = table(ratio, new String[]{"#", k.l("Product"), tr("Short", "কম"), tr("In stock", "মজুদে আছে"),
            tr("Coming (PO)", "আসছে (পিও)"), tr("Order now", "এখন অর্ডার"), tr("Orders", "অর্ডার"), tr("Days waiting", "অপেক্ষার দিন"),
            tr("Sale value", "বিক্রয়মূল্য")}, new int[]{C, L, R, R, R, R, R, R, R});

        Map<String, List<Map<String, Object>>> bySupplier = new LinkedHashMap<>();
        for (Map<String, Object> p : products) bySupplier.computeIfAbsent(Objects.toString(p.get("supplier"), ""), x -> new ArrayList<>()).add(p);
        List<Map<String, Object>> none = bySupplier.remove("");
        if (none != null) bySupplier.put("", none);   // no supplier on the product: last

        int n = 1;
        BigDecimal total = BigDecimal.ZERO;
        for (List<Map<String, Object>> rows : bySupplier.values()) {
            Map<String, Object> s = rows.get(0);
            String mobile = (String) s.get("supplierMobile");
            String name = s.get("supplier") == null ? tr("Supplier not set on the product", "পণ্যে সরবরাহকারী দেওয়া নেই")
                : k.name((String) s.get("supplierBn"), (String) s.get("supplier")) + (mobile == null || mobile.isBlank() ? "" : "  -  " + mobile);
            cell(t, name, true, Color.BLACK, new Color(0xF5, 0xF6, 0xF8), L, k.pageWidth(), ratio.length);
            for (Map<String, Object> p : rows) {
                Object u = p.get("unit");
                boolean buy = ((BigDecimal) p.get("toOrder")).signum() > 0;
                cell(t, String.valueOf(n++), false, Color.BLACK, null, C, w[0], 1);
                cell(t, k.name((String) p.get("productBn"), (String) p.get("product")) + "  " + p.get("sku"), false, Color.BLACK, null, L, w[1], 1);
                cell(t, qty(p.get("short"), u), false, Color.BLACK, null, R, w[2], 1);
                cell(t, qty(p.get("onHand"), u), false, Color.BLACK, null, R, w[3], 1);
                cell(t, qty(p.get("onOrder"), u), false, Color.BLACK, null, R, w[4], 1);
                cell(t, buy ? qty(p.get("toOrder"), u) : tr("Ordered", "অর্ডার করা"), true, buy ? RED : GREY, null, R, w[5], 1);
                cell(t, String.valueOf(p.get("orders")), false, Color.BLACK, null, R, w[6], 1);
                cell(t, String.valueOf(p.get("days")), false, Color.BLACK, null, R, w[7], 1);
                cell(t, money(p.get("value")), false, Color.BLACK, null, R, w[8], 1);
                total = total.add((BigDecimal) p.get("value"));
            }
        }
        cell(t, tr("Total", "মোট"), true, Color.BLACK, PdfKit.TINT, R, k.pageWidth() - w[8], ratio.length - 1);
        cell(t, money(total), true, Color.BLACK, PdfKit.TINT, R, w[8], 1);
        doc.add(t);
    }

    private void waiting(Document doc, List<Map<String, Object>> lines) throws DocumentException {
        doc.add(k.para(tr("2. Customers waiting, oldest first", "২. অপেক্ষায় থাকা গ্রাহক (আগের অর্ডার আগে)"), true, false, 10.5f, PdfKit.INK, L, 0, 5));
        float[] ratio = {0.95f, 0.6f, 1.25f, 2.6f, 1.5f, 3, 0.95f, 1.2f};
        float[] w = k.cols(ratio);
        PdfPTable t = table(ratio, new String[]{k.l("Date"), tr("Days", "দিন"), k.l("Invoice No"), k.l("Customer"), k.l("Salesperson"),
            k.l("Product"), tr("Short", "কম"), tr("Sale value", "বিক্রয়মূল্য")}, new int[]{L, R, L, L, L, L, R, R});
        for (Map<String, Object> l : lines) {
            String mobile = (String) l.get("mobile");
            cell(t, PdfKit.date((LocalDate) l.get("orderDate")), false, Color.BLACK, null, L, w[0], 1);
            cell(t, String.valueOf(l.get("days")), false, Color.BLACK, null, R, w[1], 1);
            cell(t, (String) l.get("soNo"), false, Color.BLACK, null, L, w[2], 1);
            cell(t, k.name((String) l.get("customerBn"), (String) l.get("customer")) + (mobile == null || mobile.isBlank() ? "" : "  " + mobile),
                false, Color.BLACK, null, L, w[3], 1);
            cell(t, (String) l.get("salesperson"), false, Color.BLACK, null, L, w[4], 1);
            cell(t, k.name((String) l.get("productBn"), (String) l.get("product")), false, Color.BLACK, null, L, w[5], 1);
            cell(t, qty(l.get("short"), l.get("unit")), true, RED, null, R, w[6], 1);
            cell(t, money(l.get("value")), false, Color.BLACK, null, R, w[7], 1);
        }
        doc.add(t);
    }

    /** Print time bottom left, page number bottom right. */
    private static final class PageNo extends PdfPageEventHelper {
        private final String printed = LocalDateTime.now(ZoneId.of("Asia/Dhaka")).format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"));

        @Override public void onEndPage(PdfWriter w, Document d) {
            Font f = FontFactory.getFont(FontFactory.HELVETICA, 8, Font.NORMAL, GREY);
            ColumnText.showTextAligned(w.getDirectContent(), L, new Phrase(printed, f), d.left(), 18, 0);
            ColumnText.showTextAligned(w.getDirectContent(), R, new Phrase("Page " + w.getPageNumber(), f), d.right(), 18, 0);
        }
    }
}
