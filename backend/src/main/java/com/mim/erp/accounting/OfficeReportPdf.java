package com.mim.erp.accounting;

import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.PageSize;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.*;
import com.mim.erp.common.ApiException;
import com.mim.erp.common.BanglaPdf;
import com.mim.erp.common.PdfKit;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.mim.erp.accounting.ReportService.bd;

/** Prints the two office reports in the layout of the old software: boxed company header, pale green column heads, full grid. */
final class OfficeReportPdf {

    private static final int L = Element.ALIGN_LEFT, C = Element.ALIGN_CENTER, R = Element.ALIGN_RIGHT;
    private static final Color CASH_HEAD = new Color(0xED, 0xFC, 0xC8), PROFIT_HEAD = new Color(0xD5, 0xFA, 0xC4), RED = new Color(0xE0, 0, 0);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd-MM-yy"), LONG_DAY = DateTimeFormatter.ofPattern("dd-MM-yyyy");
    private static final float LINE = 0.6f;

    private OfficeReportPdf() {}

    // ------------------------------------------------------------------ page
    private static final class Page {
        final Document doc; final PdfKit k; final ByteArrayOutputStream out = new ByteArrayOutputStream();

        Page(Rectangle size, boolean bn, String runningTitle) throws Exception {
            doc = new Document(size, 22, 22, 34, 40);
            PdfWriter w = PdfWriter.getInstance(doc, out);
            Marks marks = new Marks(runningTitle);
            w.setPageEvent(marks);
            doc.open();
            k = new PdfKit(bn, doc, w);
            marks.kit = k;
        }
        byte[] close() { doc.close(); return out.toByteArray(); }
    }

    /** Report name on top of every page after the first; print time and "Page n of m" at the bottom of all. */
    private static final class Marks extends PdfPageEventHelper {
        private final String title;
        private final String printed = "ARMR TECH printed " + LocalDateTime.now(ZoneId.of("Asia/Dhaka"))
            .format(DateTimeFormatter.ofPattern("dd/MM/yyyy 'on' hh:mm a", Locale.ENGLISH));
        PdfKit kit;
        private BaseFont font;
        private PdfTemplate count;

        Marks(String title) { this.title = title; }

        @Override public void onOpenDocument(PdfWriter w, Document d) {
            try {
                font = BaseFont.createFont(BaseFont.HELVETICA, BaseFont.WINANSI, false);
                count = w.getDirectContent().createTemplate(30, 12);
            } catch (Exception e) { throw new ApiException("Could not create the PDF: " + e.getMessage()); }
        }

        @Override public void onEndPage(PdfWriter w, Document d) {
            PdfContentByte cb = w.getDirectContent();
            text(cb, printed, d.left(), 22);
            String page = "Page " + w.getPageNumber() + " of ";
            float x = d.right() - 18 - font.getWidthPoint(page, 8);
            text(cb, page, x, 22);
            cb.addTemplate(count, d.right() - 18, 22);
            if (w.getPageNumber() == 1 || title == null) return;
            float y = d.top() + 5;
            if (!BanglaPdf.hasBengali(title)) { text(cb, title, d.left(), y); return; }
            try { cb.addImage(kit.paraAt(title, false, 8, Color.BLACK, L, d.left(), y - 3)); }
            catch (Exception e) { throw new ApiException("Could not create the PDF: " + e.getMessage()); }
        }

        @Override public void onCloseDocument(PdfWriter w, Document d) { text(count, String.valueOf(w.getPageNumber() - 1), 0, 0); }

        private void text(PdfContentByte cb, String s, float x, float y) {
            cb.beginText();
            cb.setFontAndSize(font, 8);
            cb.setColorFill(Color.BLACK);
            cb.showTextAligned(L, s, x, y, 0);
            cb.endText();
        }
    }

    /** Report name and period on the left, the company in a box on the right. */
    private static void header(Page p, String name, String period, String third) throws Exception {
        PdfKit k = p.k;
        float[] w = k.cols(1f, 1.35f);
        PdfPTable t = new PdfPTable(w);
        t.setWidthPercentage(100);
        String[][] rows = {{name, "MIM ENTERPRISE"}, {period, "1 No. City Corporation Market. Kawran Bazar, Tejgoan,"}, {third, "Dhaka-1215."}};
        for (int i = 0; i < 3; i++) {
            PdfPCell a = k.cell(rows[i][0], i == 0, i == 0 ? 11 : 9, Color.BLACK, L, w[0], 4);
            a.setBorder(Rectangle.NO_BORDER);
            t.addCell(a);
            PdfPCell b = k.cell(rows[i][1], i == 0, i == 0 ? 13 : 9, Color.BLACK, L, w[1], 4);
            b.setBorder(Rectangle.BOX);
            b.setBorderWidth(LINE);
            b.setPaddingBottom(6);
            t.addCell(b);
        }
        t.setSpacingAfter(10);
        p.doc.add(t);
    }

    private static PdfPCell cell(PdfKit k, String text, boolean bold, float size, Color color, int align, float w, int border) {
        PdfPCell c = k.cell(text, bold, size, color, align, w, 2.5f);
        if (!BanglaPdf.hasBengali(text)) { c.setPaddingTop(1.5f); c.setPaddingBottom(4f); }
        c.setBorder(border);
        c.setBorderWidth(LINE);
        return c;
    }

    private static PdfPCell head(PdfKit k, String text, Color color, float size, float w, Color fill, int colspan, int rowspan) {
        PdfPCell c = cell(k, text, true, size, color, C, w, Rectangle.BOX);
        c.setBackgroundColor(fill);
        c.setColspan(colspan);
        c.setRowspan(rowspan);
        return c;
    }

    private static String money(Object o) { return String.format(Locale.ENGLISH, "%,.2f", bd(o)); }
    private static String dash(Object o) { return bd(o).signum() == 0 ? "-" : money(o); }
    private static String blank(Object o) { return bd(o).signum() == 0 ? "" : money(o); }
    private static String drCr(Object o) { return money(bd(o).abs()) + (bd(o).signum() < 0 ? " Cr" : " Dr"); }
    private static String name(PdfKit k, Map<String, Object> m) { return k.name((String) m.get("nameBn"), String.valueOf(m.get("name"))); }

    // ------------------------------------------------------------------ cash book (detail)
    static byte[] cashBook(Map<String, Object> rep, boolean bn) {
        try {
            @SuppressWarnings("unchecked") Map<String, Object> a = (Map<String, Object>) rep.get("account");
            String ledger = bn && a.get("name_bn") != null ? (String) a.get("name_bn") : (String) a.get("name");
            String title = bn ? "ক্যাশ বই (বিস্তারিত)" : "Cash Book (Detail)";
            String period = LocalDate.parse((String) rep.get("from")).format(LONG_DAY) + (bn ? " থেকে " : " to ") + LocalDate.parse((String) rep.get("to")).format(LONG_DAY);
            Page p = new Page(PageSize.A4, bn, "MIM ENTERPRISE - " + title + " - " + ledger + " - " + period);
            PdfKit k = p.k;
            header(p, title, period, ledger);

            float[] w = k.cols(0.75f, 2.35f, 0.95f, 1.15f, 1.3f, 1.3f, 1.55f);
            PdfPTable t = new PdfPTable(w);
            t.setWidthPercentage(100);
            t.setHeaderRows(1);
            String[] heads = bn
                ? new String[]{"তারিখ", "বিবরণ", "ভাউচারের ধরন", "ভাউচার নং", "ডেবিট (টাকা)", "ক্রেডিট (টাকা)", "জের"}
                : new String[]{"Trans. Date", "Particulars", "Voucher Type", "Voucher Number", "Debit\n(in BDT)", "Credit\n(in BDT)", "Balance"};
            for (int i = 0; i < 7; i++) t.addCell(head(k, heads[i], Color.BLACK, 8.5f, w[i], CASH_HEAD, 1, 1));
            wide(t, k, w, bn ? "প্রারম্ভিক জের" : "Opening Balance", "", "", drCr(rep.get("opening")));

            for (Map<String, Object> r : OfficeReportService.rowsOf(rep)) {
                List<Map<String, Object>> ds = OfficeReportService.details(r);
                String who = ds.size() > 1 ? (bn ? "বিস্তারিত নিচে" : "As per Details") : ds.isEmpty() ? String.valueOf(r.get("narration")) : name(k, ds.get(0));
                String[] v = {LocalDate.parse((String) r.get("date")).format(DAY), who, type(r, bn), String.valueOf(r.get("voucher")),
                    blank(r.get("debit")), blank(r.get("credit")), drCr(r.get("balance"))};
                for (int i = 0; i < 7; i++) t.addCell(cell(k, v[i], false, 8.5f, Color.BLACK, i < 4 ? L : R, w[i], Rectangle.BOX));
                if (ds.size() < 2) continue;
                for (Map<String, Object> d : ds) {
                    String[] x = {"", name(k, d), "", drCr(d.get("amount")), "", "", ""};
                    for (int i = 0; i < 7; i++) {
                        PdfPCell c = cell(k, x[i], false, 7.5f, Color.BLACK, i == 3 ? R : L, w[i], Rectangle.BOX);
                        if (i == 1) c.setPaddingLeft(12);
                        t.addCell(c);
                    }
                }
            }
            BigDecimal closing = bd(rep.get("closing"));
            wide(t, k, w, bn ? "চলতি মোট" : "Current Total", money(rep.get("totalDebit")), money(rep.get("totalCredit")), "");
            wide(t, k, w, bn ? "জের টানা" : "Balance c/d", closing.signum() < 0 ? money(closing.abs()) : "", closing.signum() < 0 ? "" : money(closing), "");
            wide(t, k, w, bn ? "মোট (প্রারম্ভিক জেরসহ)" : "Total (with opening balance)", money(rep.get("grandTotal")), money(rep.get("grandTotal")), "");
            wide(t, k, w, bn ? "সমাপনী জের" : "Closing Balance", "", "", drCr(closing));
            p.doc.add(t);
            return p.close();
        } catch (Exception e) {
            throw new ApiException("Could not create the PDF: " + e.getMessage());
        }
    }

    /** Bold line across the first four columns, with the two totals and the balance. */
    private static void wide(PdfPTable t, PdfKit k, float[] w, String label, String debit, String credit, String balance) {
        PdfPCell c = cell(k, label, true, 9, Color.BLACK, R, w[0] + w[1] + w[2] + w[3], Rectangle.BOX);
        c.setColspan(4);
        t.addCell(c);
        t.addCell(cell(k, debit, true, 8.5f, Color.BLACK, R, w[4], Rectangle.BOX));
        t.addCell(cell(k, credit, true, 8.5f, Color.BLACK, R, w[5], Rectangle.BOX));
        t.addCell(cell(k, balance, true, 8.5f, Color.BLACK, R, w[6], Rectangle.BOX));
    }

    private static String type(Map<String, Object> r, boolean bn) {
        String s = switch (String.valueOf(r.get("kind"))) {
            case "CONTRA" -> bn ? "কন্ট্রা" : "Contra";
            case "PAYMENT" -> bn ? "পরিশোধ" : "Payment";
            case "PETTY_CASH" -> bn ? "খুচরা নগদ" : "Petty cash";
            case "RECEIPT" -> bn ? "প্রাপ্তি" : "Receipt";
            case "SALES_DELIVERY", "SALES_INVOICE" -> bn ? "বিক্রয় বিল" : "Sales Invoice";
            case "SALES_RETURN" -> bn ? "বিক্রয় ফেরত" : "Sales Return";
            default -> bn ? "জার্নাল" : "Journal";
        };
        return Boolean.TRUE.equals(r.get("reversal")) ? s + (bn ? " (বাতিল)" : " (reversed)") : s;
    }

    // ------------------------------------------------------------------ debtor wise profitability
    @SuppressWarnings("unchecked")
    static byte[] debtorProfit(Map<String, Object> rep, boolean bn) {
        try {
            String title = bn ? "দেনাদার অনুযায়ী লাভের বিবরণী" : "Debtor Wise Profitability Statement";
            String period = PdfKit.date(LocalDate.parse((String) rep.get("from"))) + (bn ? " থেকে " : " to ") + PdfKit.date(LocalDate.parse((String) rep.get("to")));
            Page p = new Page(PageSize.A4.rotate(), bn, "MIM ENTERPRISE - " + title + " - " + period);
            PdfKit k = p.k;
            header(p, title, period, "");

            float[] w = k.cols(2.25f, 1.3f, 1.05f, 1.35f, 0.95f, 1.35f, 1.3f, 1.05f, 1.35f, 1.05f, 1.35f, 1.25f, 1.35f);
            PdfPTable t = new PdfPTable(w);
            t.setWidthPercentage(100);
            t.setHeaderRows(2);
            String[] h = bn
                ? new String[]{"পার্টির নাম", "প্রারম্ভিক জের", "বিক্রয় পরিমাণ", "বিল", "সমন্বয়", "মোট", "আদায়", "সমন্বয়", "মোট আদায়", "বিক্রয় ফেরত", "ক্রয় মূল্য", "লাভ", "সমাপনী জের"}
                : new String[]{"Name of Parties", "Opening Balance", "Sales Quantity", "Bill Submitted", "Adj", "Total", "Collection", "Adj", "Total Collection", "Sales Return", "Purchases Amount", "Profit Amount", "Closing Balance"};
            for (int i = 0; i < 13; i++) {
                if (i == 3) t.addCell(head(k, bn ? "ডেবিট" : "Debited By", Color.BLACK, 7.5f, w[3] + w[4], PROFIT_HEAD, 2, 1));
                else if (i == 6) t.addCell(head(k, bn ? "ক্রেডিট" : "Credited By", Color.BLACK, 7.5f, w[6] + w[7] + w[8], PROFIT_HEAD, 3, 1));
                else if (i != 4 && i != 7 && i != 8) t.addCell(head(k, h[i], i == 10 || i == 11 ? RED : Color.BLACK, 7.5f, w[i], PROFIT_HEAD, 1, 2));
            }
            for (int i : new int[]{3, 4, 6, 7, 8}) t.addCell(head(k, h[i], Color.BLACK, 7.5f, w[i], PROFIT_HEAD, 1, 1));

            for (Map<String, Object> g : (List<Map<String, Object>>) rep.get("groups")) {
                PdfPCell c = cell(k, name(k, g), true, 8.5f, Color.BLACK, L, k.pageWidth(), Rectangle.BOX);
                c.setColspan(13);
                t.addCell(c);
                for (Map<String, Object> r : OfficeReportService.rowsOf(g)) line(t, k, w, name(k, r), r, false);
                line(t, k, w, bn ? "উপমোট" : "Sub Total :", (Map<String, Object>) g.get("totals"), true);
            }
            line(t, k, w, bn ? "সর্বমোট" : "Grand Total :", (Map<String, Object>) rep.get("totals"), true);
            p.doc.add(t);
            return p.close();
        } catch (Exception e) {
            throw new ApiException("Could not create the PDF: " + e.getMessage());
        }
    }

    private static void line(PdfPTable t, PdfKit k, float[] w, String label, Map<String, Object> m, boolean total) {
        t.addCell(cell(k, label, total, 7, Color.BLACK, total ? R : L, w[0], Rectangle.BOX));
        int i = 1;
        for (String col : OfficeReportService.COLS)
            t.addCell(cell(k, total ? money(m.get(col)) : dash(m.get(col)), total, 6.8f, Color.BLACK, R, w[i++], Rectangle.BOX));
    }
}
