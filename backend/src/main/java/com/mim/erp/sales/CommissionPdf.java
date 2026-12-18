package com.mim.erp.sales;

import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import com.mim.erp.common.PdfKit;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Sales Person Commission on A4, laid out like the old system's printout: company name and address, title, period;
 * a boxed column header; each salesperson's name as a group line, then one row per invoice and a Sub Total;
 * print time bottom left and "Page n of m" bottom right.
 */
final class CommissionPdf {

    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd-MM-yyyy");
    private static final NumberFormat MONEY = NumberFormat.getNumberInstance(Locale.US);   // 1,205,400.00 as on the old report
    static { MONEY.setMinimumFractionDigits(2); MONEY.setMaximumFractionDigits(2); }
    private static final Color RULE = new Color(215, 215, 215);

    private CommissionPdf() {}

    private static String money(Object o) {
        return MONEY.format(o == null ? BigDecimal.ZERO : new BigDecimal(o.toString()));
    }

    private static String dmy(Object iso) { return LocalDate.parse(iso.toString()).format(DMY); }

    /** Print time bottom left, "Page n of m" bottom right (m filled in when the document closes). */
    private static final class Footer extends PdfPageEventHelper {
        private final String printed = LocalDateTime.now(ZoneId.of("Asia/Dhaka")).format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss"));
        private PdfTemplate total;
        private BaseFont font;

        @Override public void onOpenDocument(PdfWriter w, Document d) {
            total = w.getDirectContent().createTemplate(30, 12);
            try { font = BaseFont.createFont(BaseFont.HELVETICA, BaseFont.WINANSI, false); } catch (Exception e) { throw new RuntimeException(e); }
        }

        @Override public void onEndPage(PdfWriter w, Document d) {
            PdfContentByte cb = w.getDirectContent();
            String page = "Page " + w.getPageNumber() + " of ";
            float x = d.right() - 22;
            cb.beginText();
            cb.setFontAndSize(font, 8.5f);
            cb.setColorFill(Color.BLACK);
            cb.showTextAligned(Element.ALIGN_LEFT, printed, d.left(), 24, 0);
            cb.showTextAligned(Element.ALIGN_RIGHT, page, x, 24, 0);
            cb.endText();
            cb.addTemplate(total, x, 24);
        }

        @Override public void onCloseDocument(PdfWriter w, Document d) {
            total.beginText();
            total.setFontAndSize(font, 8.5f);
            total.setColorFill(Color.BLACK);
            total.showText(String.valueOf(w.getPageNumber() - 1 < 1 ? 1 : w.getPageNumber() - 1));
            total.endText();
        }
    }

    private static Font f(boolean bold, boolean italic, float size) {
        String n = bold && italic ? FontFactory.HELVETICA_BOLDOBLIQUE : bold ? FontFactory.HELVETICA_BOLD
            : italic ? FontFactory.HELVETICA_OBLIQUE : FontFactory.HELVETICA;
        return FontFactory.getFont(n, size, Font.NORMAL, Color.BLACK);
    }

    /** A plain cell; Bangla text goes through PdfKit so it shapes correctly. */
    private static PdfPCell c(PdfKit k, String text, boolean bold, boolean italic, float size, int align, float width) {
        PdfPCell cell = text != null && com.mim.erp.common.BanglaPdf.hasBengali(text)
            ? k.cell(text, bold, italic, size, Color.BLACK, align, width, 3)
            : new PdfPCell(new Phrase(text == null ? "" : text, f(bold, italic, size)));
        cell.setHorizontalAlignment(align);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
        cell.setBorder(Rectangle.NO_BORDER);
        cell.setPaddingTop(4.5f);
        cell.setPaddingBottom(5);
        return cell;
    }

    @SuppressWarnings("unchecked")
    static byte[] render(Map<String, Object> rep, boolean bn) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Document doc = new Document(PageSize.A4, 46, 40, 30, 50);
            PdfWriter writer = PdfWriter.getInstance(doc, out);
            writer.setPageEvent(new Footer());
            doc.open();
            PdfKit k = new PdfKit(bn, doc, writer);
            int L = Element.ALIGN_LEFT, R = Element.ALIGN_RIGHT, C = Element.ALIGN_CENTER;

            doc.add(k.para("MIM ENTERPRISE", true, false, 15, Color.BLACK, C, 0, 4));
            doc.add(k.para("1 No. City Corporation Market. Kawran Bazar, Tejgoan, Dhaka-1215.", false, false, 10.5f, Color.BLACK, C, 0, 6));
            doc.add(k.para(bn ? "বিক্রয়কর্মী কমিশন" : "Sales Person Commission", true, false, 12.5f, Color.BLACK, C, 0, 4));
            doc.add(k.para(dmy(rep.get("from")) + (bn ? " থেকে " : " to ") + dmy(rep.get("to")), false, false, 11, Color.BLACK, C, 0, 6));

            float[] ratio = {1.5f, 1.45f, 1.15f, 1.65f, 1.3f, 1.0f};
            float[] w = k.cols(ratio);
            PdfPTable t = new PdfPTable(ratio);
            t.setWidthPercentage(100);
            t.setHeaderRows(1);

            String[][] heads = bn
                ? new String[][]{{"বিক্রয়কর্মীর নাম", ""}, {"লেনদেনের তারিখ", ""}, {"ইনভয়েস নং", ""},
                                 {"কমিশন (ফ্ল্যাট/%)", "(টাকায়)"}, {"নিট টাকা", "(টাকায়)"}, {"কমিশন", "(টাকায়)"}}
                : new String[][]{{"Sales Person Name", ""}, {"Transaction Date", ""}, {"Invoice No.", ""},
                                 {"Commission(Flat/%)", "(in BDT)"}, {"Net Amount", "(in BDT)"}, {"Commission", "(in BDT)"}};
            int[] headAlign = {L, L, L, R, R, R};
            for (int i = 0; i < heads.length; i++) {
                PdfPCell h;
                if (bn) h = k.cell(heads[i][0] + (heads[i][1].isEmpty() ? "" : " " + heads[i][1]), false, false, 9, Color.BLACK, headAlign[i], w[i], 3);
                else {
                    Phrase p = new Phrase(heads[i][0], f(false, true, 9));
                    if (!heads[i][1].isEmpty()) p.add(new Chunk("\n" + heads[i][1], f(false, true, 9)));
                    h = new PdfPCell(p);
                    h.setHorizontalAlignment(headAlign[i]);
                }
                h.setVerticalAlignment(Element.ALIGN_TOP);
                h.setPaddingTop(5); h.setPaddingBottom(7); h.setPaddingLeft(i == 0 ? 8 : 3); h.setPaddingRight(3);
                // one box round the whole header row
                h.setBorder(Rectangle.TOP | Rectangle.BOTTOM | (i == 0 ? Rectangle.LEFT : 0) | (i == heads.length - 1 ? Rectangle.RIGHT : 0));
                h.setBorderWidth(0.9f);
                t.addCell(h);
            }

            List<Map<String, Object>> groups = (List<Map<String, Object>>) rep.get("groups");
            if (groups.isEmpty()) {
                PdfPCell none = c(k, bn ? "এই সময়ে কোনো বিক্রয় নেই" : "No sales in this period", false, true, 9.5f, L, k.pageWidth());
                none.setColspan(6);
                t.addCell(none);
            }
            for (Map<String, Object> g : groups) {
                String name = bn && g.get("labelBn") != null ? (String) g.get("labelBn") : (String) g.get("label");
                PdfPCell gc = c(k, name, true, true, 9.5f, L, k.pageWidth());
                gc.setColspan(6);
                gc.setPaddingLeft(8);
                t.addCell(gc);
                for (Map<String, Object> r : (List<Map<String, Object>>) g.get("rows")) {
                    String rate = money(r.get("rate")) + ("PCT".equals(r.get("kind")) && new BigDecimal(r.get("rate").toString()).signum() != 0 ? "%" : "");
                    PdfPCell[] cells = {
                        c(k, "", false, false, 9.5f, L, w[0]),
                        c(k, dmy(r.get("date")), false, true, 9.5f, C, w[1]),
                        c(k, String.valueOf(r.get("invoiceNo")), false, true, 9.5f, C, w[2]),
                        c(k, rate, false, true, 9.5f, R, w[3]),
                        c(k, money(r.get("net")), false, false, 10.5f, R, w[4]),
                        c(k, money(r.get("commission")), true, false, 9, R, w[5]),
                    };
                    for (int i = 0; i < cells.length; i++) {
                        if (i > 0) { cells[i].setBorder(Rectangle.BOTTOM); cells[i].setBorderColor(RULE); cells[i].setBorderWidth(0.5f); }
                        t.addCell(cells[i]);
                    }
                }
                PdfPCell st = c(k, bn ? "উপমোট :" : "Sub Total :", true, false, 8.5f, L, w[0] + w[1] + w[2] + w[3]);
                st.setColspan(4);
                st.setPaddingLeft(10);
                t.addCell(st);
                PdfPCell sn = c(k, money(g.get("net")), true, false, 11, R, w[4]);
                sn.setPhrase(new Phrase(money(g.get("net")), FontFactory.getFont(FontFactory.TIMES_BOLD, 12, Font.NORMAL, Color.BLACK)));
                t.addCell(sn);
                t.addCell(c(k, money(g.get("commission")), true, false, 9, R, w[5]));
            }
            if (groups.size() > 1) {
                PdfPCell gt = c(k, bn ? "সর্বমোট :" : "Grand Total :", true, false, 9, L, w[0] + w[1] + w[2] + w[3]);
                gt.setColspan(4);
                gt.setPaddingLeft(10);
                gt.setBorder(Rectangle.TOP); gt.setBorderWidth(0.9f);
                t.addCell(gt);
                PdfPCell gn = c(k, "", true, false, 11, R, w[4]);
                gn.setPhrase(new Phrase(money(rep.get("net")), FontFactory.getFont(FontFactory.TIMES_BOLD, 12, Font.NORMAL, Color.BLACK)));
                gn.setBorder(Rectangle.TOP); gn.setBorderWidth(0.9f);
                t.addCell(gn);
                PdfPCell gcm = c(k, money(rep.get("commission")), true, false, 9, R, w[5]);
                gcm.setBorder(Rectangle.TOP); gcm.setBorderWidth(0.9f);
                t.addCell(gcm);
            }
            doc.add(t);
            doc.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new com.mim.erp.common.ApiException("Could not make the PDF: " + e.getMessage());
        }
    }
}
