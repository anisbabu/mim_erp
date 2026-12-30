package com.mim.erp.sales;

import com.lowagie.text.*;
import com.lowagie.text.Font;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.mim.erp.common.BanglaPdf;
import com.mim.erp.common.PdfKit;

import java.awt.Color;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The body of the printed sales slips, which all look alike: title, a framed block with the customer and the facts
 * of the document, then the goods in a table. The invoice adds prices, totals and the total in words; a challan and
 * a token show goods and quantities only. No signature lines and no account balance: the slips never carry them.
 */
final class InvoicePdf {

    private static final int L = Element.ALIGN_LEFT, C = Element.ALIGN_CENTER, R = Element.ALIGN_RIGHT;
    private static final Color RULE = new Color(0xA9, 0xB8, 0xCC), SOFT = new Color(0x55, 0x60, 0x70);
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private InvoicePdf() {}

    /** One product (or Set) as the customer sees it; lineDiscount is the part of discountAmt given as a % on the line itself. */
    record Line(String name, BigDecimal qty, String unit, BigDecimal gross, BigDecimal discount, BigDecimal lineDiscount) {}

    /** One row of a challan or token. */
    record Goods(String name, BigDecimal qty, String unit) {}

    /** One line of the details block; {@code bold} makes the value stand out. */
    record Fact(String label, String value, boolean bold) {}

    /**
     * {@code names}: the customer's name lines, the first one bold. {@code market}: a Market Bill, whose block is titled
     * Client Name. {@code details}: the heading over the facts, e.g. "Invoice Details".
     */
    record Head(boolean market, List<String> names, String address, String mobile, String details, List<Fact> facts,
                String salesperson, String branch) {}

    /** Title and header block: the top of every slip. */
    static void top(Document doc, PdfKit k, String title, Head h) throws DocumentException {
        doc.add(k.title(title, 14, PdfKit.INK, C, 0, 6));
        doc.add(head(k, h));
    }

    /** The goods of a challan or token: # | Product Name | Qty. */
    static void goods(Document doc, PdfKit k, List<Goods> rows) throws DocumentException {
        float[] w = k.cols(20f, 289f, 70f);
        String[] heads = {"#", "Product Name", "Qty"};
        PdfPTable t = table(w);
        for (int i = 0; i < w.length; i++) add(t, k, k.l(heads[i]), true, 9, PdfKit.INK, i == 1 ? L : C, w[i], 1, Rectangle.BOX, PdfKit.TINT);
        int n = 0;
        for (Goods g : rows) {
            add(t, k, String.valueOf(++n), false, 9, Color.BLACK, C, w[0], 1, Rectangle.BOX, null);
            add(t, k, g.name() == null ? "" : g.name(), false, 9, Color.BLACK, L, w[1], 1, Rectangle.BOX, null);
            add(t, k, k.qty(g.qty(), g.unit()), false, 9, Color.BLACK, R, w[2], 1, Rectangle.BOX, null);
        }
        t.setSpacingAfter(k.bn() ? 14 : 4);
        doc.add(t);
    }

    /** The warehouse a token is for, in a band across the slip. */
    static void band(Document doc, PdfKit k, String text) throws DocumentException {
        PdfPTable t = table(new float[]{k.pageWidth()});
        add(t, k, text, true, 10.5f, PdfKit.INK, C, k.pageWidth(), 1, Rectangle.BOX, PdfKit.TINT);
        t.setSpacingAfter(8);
        doc.add(t);
    }

    static void thanks(Document doc, PdfKit k) throws DocumentException {
        doc.add(k.para(k.l("Thank you for your business with us."), false, true, 8.5f, SOFT, C, 12, 0));
    }

    static void invoice(Document doc, PdfKit k, String title, Head h, List<Line> lines, BigDecimal transport, BigDecimal lifting) throws DocumentException {
        top(doc, k, title, h);
        BigDecimal total = products(doc, k, lines, transport, lifting);
        words(doc, k, total);
        thanks(doc, k);
    }

    // ------------------------------------------------------------------ customer and invoice facts
    private static PdfPTable head(PdfKit k, Head h) throws DocumentException {
        float[] w = k.cols(66f, 34f);   // the facts are short: the customer gets the room
        PdfPTable t = table(w);
        t.setSpacingAfter(8);

        add(t, k, k.l(h.market() ? "Client Name" : "Customer"), true, 8, Color.BLACK, L, w[0], 1, Rectangle.BOX, PdfKit.TINT);
        add(t, k, k.l(h.details()), true, 8, Color.BLACK, L, w[1], 1, Rectangle.BOX, PdfKit.TINT);

        float in = 5;   // space between the frame and what stands in it
        float lw = w[0] - 2 * in;
        float[] rw = {60f, w[1] - 2 * in - 60f};
        PdfPTable left = table(new float[]{lw}), right = table(rw);
        for (int i = 0; i < h.names().size(); i++) wide(left, k, h.names().get(i), true, i == 0 ? 9.5f : 9, lw);
        wide(left, k, k.l("Mobile") + ": " + orDash(h.mobile()), false, 8.5f, lw);
        wide(left, k, k.l("Address") + ": " + orDash(h.address()), false, 8.5f, lw);
        for (Fact f : h.facts()) if (f.value() != null && !f.value().isBlank()) fact(right, k, f.label(), f.value(), f.bold(), rw);
        frame(t, left, in, 1);
        frame(t, right, in, 1);

        // one row across both blocks, so a long branch name does not need a wide right block
        float all = w[0] + w[1] - 2 * in;
        float[] fw = {all * 0.55f, all * 0.45f};
        PdfPTable foot = table(fw);
        wide(foot, k, k.l("Salesperson") + ": " + orDash(h.salesperson()), false, 8.5f, fw[0]);
        wide(foot, k, k.l("Branch Name") + ": " + orDash(h.branch()), false, 8.5f, fw[1]);
        frame(t, foot, in, 2);
        return t;
    }

    private static void frame(PdfPTable t, PdfPTable inner, float in, int span) {
        PdfPCell c = new PdfPCell(inner);
        c.setColspan(span);
        c.setPadding(in);
        c.setPaddingTop(3);
        c.setPaddingBottom(3.5f);
        c.setBorderWidth(0.5f);
        c.setBorderColor(RULE);
        t.addCell(c);
    }

    /** A row of the framed block; a long name or address uses the full width of the block. */
    private static void wide(PdfPTable t, PdfKit k, String s, boolean bold, float size, float width) {
        PdfPCell c = text(k, s, bold, size, Color.BLACK, L, width, 1.5f);
        c.setVerticalAlignment(Element.ALIGN_TOP);
        c.setPaddingLeft(0);
        c.setBorder(Rectangle.NO_BORDER);
        t.addCell(c);
    }

    private static void fact(PdfPTable t, PdfKit k, String label, String value, boolean bold, float[] w) {
        PdfPCell a = text(k, k.l(label) + ":", false, 8, Color.BLACK, L, w[0], 1.5f);
        PdfPCell b = text(k, orDash(value), bold, 8.5f, Color.BLACK, L, w[1], 1.5f);
        for (PdfPCell c : new PdfPCell[]{a, b}) {
            c.setPaddingLeft(0);
            c.setVerticalAlignment(Element.ALIGN_TOP);
            c.setBorder(Rectangle.NO_BORDER);
            t.addCell(c);
        }
    }

    // ------------------------------------------------------------------ products and totals
    /** With a % on any line: # | Product Name | Qty | Rate | % | New Price | Gross Price; otherwise without the % and the New Price. */
    private static BigDecimal products(Document doc, PdfKit k, List<Line> lines, BigDecimal transport, BigDecimal lifting) throws DocumentException {
        boolean pct = lines.stream().anyMatch(l -> l.lineDiscount().signum() > 0);
        float[] w = pct ? k.cols(k.bn() ? 21f : 16f, k.bn() ? 144f : 149f, 38f, 44f, 29f, 44f, 55f) : k.cols(20f, 199f, 48f, 52f, 60f);
        String[] heads = pct ? new String[]{"#", "Product Name", "Qty", "Rate", "%", "New Price", "Gross Price"}
            : new String[]{"#", "Product Name", "Qty", "Rate", "Gross Price"};
        int cols = w.length, last = cols - 1;
        float pt = pct ? 8 : 8.5f;   // seven columns need the smaller size to keep a product name on one line
        PdfPTable t = table(w);
        for (int i = 0; i < cols; i++)
            add(t, k, k.l(heads[i]), true, pt, PdfKit.INK, i == 1 ? L : C, w[i], 1, Rectangle.BOX, PdfKit.TINT);

        boolean oneUnit = lines.stream().map(l -> l.unit() == null ? "" : l.unit().trim().toUpperCase()).distinct().count() == 1;
        BigDecimal qty = BigDecimal.ZERO, sub = BigDecimal.ZERO, billOff = BigDecimal.ZERO;
        int sl = 0;
        for (Line l : lines) {
            BigDecimal n = l.qty() == null ? BigDecimal.ZERO : l.qty(), net = l.gross().subtract(l.lineDiscount());
            qty = qty.add(n);
            sub = sub.add(net);
            billOff = billOff.add(l.discount().subtract(l.lineDiscount()));
            List<String> v = new ArrayList<>(List.of(String.valueOf(++sl), l.name() == null ? "" : l.name(), k.qty(n, l.unit()), money(per(l.gross(), n))));
            if (pct) {
                v.add(l.lineDiscount().signum() == 0 || l.gross().signum() == 0 ? "-"
                    : l.lineDiscount().multiply(HUNDRED).divide(l.gross(), 2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "%");
                v.add(money(per(net, n)));
            }
            v.add(money(net));
            for (int i = 0; i < cols; i++)
                add(t, k, v.get(i), false, pt, Color.BLACK, i == 0 ? C : i == 1 ? L : R, w[i], 1, Rectangle.BOX, null);
        }

        // the totals are rows of the same table: label on the right, next to its amount
        add(t, k, k.l("Sub Total"), true, 8.5f, Color.BLACK, L, w[0] + w[1], 2, Rectangle.BOX, null);
        add(t, k, oneUnit ? k.qty(qty, lines.isEmpty() ? null : lines.get(0).unit()) : "", true, 8.5f, Color.BLACK, R, w[2], 1, Rectangle.BOX, null);
        add(t, k, "", false, 8.5f, Color.BLACK, L, 10, last - 3, Rectangle.BOX, null);
        add(t, k, money(sub), true, 8.5f, Color.BLACK, R, w[last], 1, Rectangle.BOX, null);

        float label = 0;
        for (int i = 0; i < last; i++) label += w[i];
        if (billOff.signum() > 0) under(t, k, "Less: Discount", "-" + money(billOff), label, w[last], last);
        for (var x : additions(transport, lifting).entrySet()) under(t, k, x.getKey(), money(x.getValue()), label, w[last], last);
        BigDecimal total = sub.subtract(billOff).add(transport);
        add(t, k, k.l("Invoice Total"), true, 9.5f, PdfKit.INK, R, label, last, Rectangle.BOX, PdfKit.TINT);
        add(t, k, money(total), true, 9.5f, PdfKit.INK, R, w[last], 1, Rectangle.BOX, PdfKit.TINT);
        // for information, so under the total: the New Price already has the % taken off
        if (pct) {
            BigDecimal inPrice = lines.stream().map(Line::lineDiscount).reduce(BigDecimal.ZERO, BigDecimal::add);
            under(t, k, "Discount already given in New Price", money(inPrice), label, w[last], last);
            add(t, k, k.l("Total Discount Given"), true, 8.5f, Color.BLACK, R, label, last, Rectangle.BOX, null);
            add(t, k, money(inPrice.add(billOff)), true, 8.5f, Color.BLACK, R, w[last], 1, Rectangle.BOX, null);
        }
        t.setSpacingAfter(8);
        doc.add(t);
        return total;
    }

    private static void under(PdfPTable t, PdfKit k, String label, String amount, float labelW, float amountW, int last) {
        add(t, k, k.l(label), false, 8.5f, Color.BLACK, R, labelW, last, Rectangle.BOX, null);
        add(t, k, amount, false, 8.5f, Color.BLACK, R, amountW, 1, Rectangle.BOX, null);
    }

    /** What is added under the goods, one row each: transport and lifting; one joint row when the sale has only a single amount for both. */
    private static Map<String, BigDecimal> additions(BigDecimal transport, BigDecimal lifting) {
        Map<String, BigDecimal> rows = new LinkedHashMap<>();
        if (lifting == null) rows.put("Add: *Transport & Lifting", transport);
        else {
            rows.put("Add: *Transport", transport.subtract(lifting));
            rows.put("Add: *Lifting", lifting);
        }
        rows.values().removeIf(v -> v.signum() <= 0);
        return rows;
    }

    private static void words(Document doc, PdfKit k, BigDecimal total) throws DocumentException {
        PdfPTable t = table(new float[]{k.pageWidth()});
        PdfPCell c;
        if (k.bn()) c = text(k, k.l("Inword") + ": " + com.mim.erp.accounting.ChequeReceiptPdf.banglaWords(total) + "।", true, 9, Color.BLACK, L, k.pageWidth(), 4);
        else {
            Phrase p = new Phrase();
            p.add(new Chunk("In Word: ", FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8.5f, Font.NORMAL, PdfKit.INK)));
            p.add(new Chunk("(in BDT) " + SalesService.invoiceWords(total).replace(" Taka", "").replace("Only.", "Only"), FontFactory.getFont(FontFactory.HELVETICA, 8.5f)));
            c = new PdfPCell(p);
            c.setPadding(4);
            c.setPaddingBottom(5.5f);
        }
        c.setBorder(Rectangle.TOP | Rectangle.BOTTOM);
        c.setBorderWidth(0.5f);
        c.setBorderColor(RULE);
        t.addCell(c);
        t.setSpacingAfter(k.bn() ? 10 : 0);
        doc.add(t);
    }

    // ------------------------------------------------------------------ helpers
    private static PdfPTable table(float[] w) {
        PdfPTable t = new PdfPTable(w);
        t.setWidthPercentage(100);
        return t;
    }

    private static String orDash(String s) {
        return s == null || s.isBlank() ? "—" : s.trim();
    }

    private static BigDecimal per(BigDecimal amount, BigDecimal qty) {
        return qty.signum() == 0 ? BigDecimal.ZERO : amount.divide(qty, 2, RoundingMode.HALF_UP);
    }

    private static String money(BigDecimal v) {
        return new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.ENGLISH)).format(v.setScale(2, RoundingMode.HALF_UP));
    }

    /** Text with its ink in the middle of the cell: Bangla is drawn as an image whose blank descender space sits below the ink. */
    private static PdfPCell text(PdfKit k, String s, boolean bold, float size, Color color, int align, float width, float pad) {
        PdfPCell c = k.cell(s, bold, size, color, align, width, pad);
        if (BanglaPdf.hasBengali(s)) {
            float d = Math.min(2.3f, c.getPaddingBottom());
            c.setPaddingTop(c.getPaddingTop() + d);
            c.setPaddingBottom(c.getPaddingBottom() - d);
        }
        return c;
    }

    private static void add(PdfPTable t, PdfKit k, String s, boolean bold, float size, Color color, int align, float width, int span, int border, Color bg) {
        PdfPCell c = text(k, s, bold, size, color, align, width, 3);
        if (!BanglaPdf.hasBengali(s)) {
            c.setPaddingTop(3.5f);
            c.setPaddingBottom(5);
        }
        c.setColspan(span);
        if (align != L && !BanglaPdf.hasBengali(s)) c.setNoWrap(true);   // figures and their headings never break in two
        c.setBorder(border);
        c.setBorderWidth(0.5f);
        c.setBorderColor(RULE);
        if (bg != null) c.setBackgroundColor(bg);
        t.addCell(c);
    }
}
