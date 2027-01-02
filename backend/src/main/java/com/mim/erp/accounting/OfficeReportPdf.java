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

/** Prints the office reports: sales register, cash book and supplier-wise sales in the blue house style, debtor profitability in the boxed grid of the old software. */
final class OfficeReportPdf {

    private static final int L = Element.ALIGN_LEFT, C = Element.ALIGN_CENTER, R = Element.ALIGN_RIGHT;
    private static final Color PROFIT_HEAD = new Color(0xD5, 0xFA, 0xC4), RED = new Color(0xE0, 0, 0);
    private static final DateTimeFormatter LONG_DAY = DateTimeFormatter.ofPattern("dd-MM-yyyy");
    private static final float LINE = 0.6f;

    private OfficeReportPdf() {}

    // ------------------------------------------------------------------ page
    private static final class Page {
        final Document doc; final PdfKit k; final PdfWriter w; final ByteArrayOutputStream out = new ByteArrayOutputStream();

        Page(Rectangle size, boolean bn, String runningTitle) throws Exception {
            this(new Document(size, 22, 22, 34, 40), bn, new Marks(runningTitle));
        }
        Page(Document document, boolean bn, Marks marks) throws Exception {
            doc = document;
            w = PdfWriter.getInstance(doc, out);
            w.setPageEvent(marks);
            doc.open();
            k = new PdfKit(bn, doc, w);
            marks.kit = k;
        }
        PdfWriter writer() { return w; }
        byte[] close() { doc.close(); return out.toByteArray(); }
    }

    /** Report name on top of every page after the first; print time and "Page n of m" at the bottom of all. */
    private static class Marks extends PdfPageEventHelper {
        final String title;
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
            float foot = footY();
            text(cb, printed, d.left(), foot);
            String page = "Page " + w.getPageNumber() + " of ";
            float x = d.right() - 18 - font.getWidthPoint(page, 8);
            text(cb, page, x, foot);
            cb.addTemplate(count, d.right() - 18, foot);
            if (w.getPageNumber() > 1 && title != null) top(cb, d);
        }

        float footY() { return 22; }

        void top(PdfContentByte cb, Document d) { line(cb, title, 8, d.left(), d.top() + 5); }

        final void line(PdfContentByte cb, String s, float size, float x, float y) {
            if (!BanglaPdf.hasBengali(s)) { text(cb, font, size, s, x, y); return; }
            try { cb.addImage(kit.paraAt(s, false, size, Color.BLACK, L, x, y - 3)); }
            catch (Exception e) { throw new ApiException("Could not create the PDF: " + e.getMessage()); }
        }

        @Override public void onCloseDocument(PdfWriter w, Document d) { text(count, String.valueOf(w.getPageNumber() - 1), 0, 0); }

        private void text(PdfContentByte cb, String s, float x, float y) { text(cb, font, 8, s, x, y); }

        static void text(PdfContentByte cb, BaseFont font, float size, String s, float x, float y) {
            cb.beginText();
            cb.setFontAndSize(font, size);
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
    /** A quantity: 5 and 1,000, never 5.00; 2.5 stays. */
    private static String count(Object o) { return new java.text.DecimalFormat("#,##0.###", java.text.DecimalFormatSymbols.getInstance(Locale.ENGLISH)).format(bd(o)); }
    private static String dash(Object o) { return bd(o).signum() == 0 ? "-" : money(o); }
    private static String blank(Object o) { return bd(o).signum() == 0 ? "" : money(o); }
    private static String drCr(Object o) { return money(bd(o).abs()) + (bd(o).signum() < 0 ? " Cr" : " Dr"); }
    private static String name(PdfKit k, Map<String, Object> m) { return k.name((String) m.get("nameBn"), String.valueOf(m.get("name"))); }

    // ------------------------------------------------------------------ cash book (detail)
    /** Column widths in points: date, particulars, voucher type, voucher number, debit, credit, balance. */
    private static final float[] CASH = {54, 168, 72, 60, 60, 60, 78};

    /** Every voucher that moved cash with the balance after it, in the look of the sales register. */
    static byte[] cashBook(Map<String, Object> rep, boolean bn) {
        try {
            @SuppressWarnings("unchecked") Map<String, Object> a = (Map<String, Object>) rep.get("account");
            String ledger = bn && a.get("name_bn") != null ? (String) a.get("name_bn") : (String) a.get("name");
            String title = bn ? "ক্যাশ বই (বিস্তারিত)" : "Cash Book (Detail)";
            String period = ledger + " | " + longDay(rep.get("from")) + (bn ? " থেকে " : " to ") + longDay(rep.get("to"));
            Page p = registerPage(title, period, bn);
            PdfKit k = p.k;

            PdfPTable t = new PdfPTable(CASH);
            t.setWidthPercentage(100);
            t.setHeaderRows(1);
            String[] heads = bn
                ? new String[]{"তারিখ", "বিবরণ", "ভাউচারের ধরন", "ভাউচার নং", "ডেবিট", "ক্রেডিট", "জের"}
                : new String[]{"Date", "Particulars", "Voucher Type", "Voucher No", "Debit", "Credit", "Balance"};
            for (int i = 0; i < CASH.length; i++) t.addCell(registerHead(k, heads[i], i < 4 ? L : R, CASH[i], i < 4 ? 6 : i == 6 ? 5.5f : 1, bn));
            cashTotal(t, k, Reg.SUM, bn ? "প্রারম্ভিক জের :" : "Opening Balance :", "", "", drCr(rep.get("opening")));

            List<Map<String, Object>> rows = OfficeReportService.rowsOf(rep);
            boolean allShops = a.get("code") == null && rows.stream().map(r -> r.get("shop")).filter(java.util.Objects::nonNull).distinct().count() > 1;
            if (rows.isEmpty()) {
                PdfPCell c = registerCell(k, new Part(bn ? "এই সময়ে কোনো লেনদেন নেই" : "No transactions in this period", false, L, CASH.length, 6), 552, REG_SIZE, Color.BLACK, false);
                c.setBorder(Rectangle.NO_BORDER);
                t.addCell(c);
            }
            for (Map<String, Object> r : rows) {
                List<Map<String, Object>> ds = OfficeReportService.details(r);
                boolean split = ds.size() > 1;
                String who = split ? (bn ? "বিস্তারিত নিচে" : "As per Details") : ds.isEmpty() ? String.valueOf(r.get("narration")) : name(k, ds.get(0));
                if (allShops && r.get("shop") != null) who += " - " + k.name((String) r.get("shopBn"), (String) r.get("shop"));
                cashRow(t, k, Color.BLACK, !split, 6, longDay(r.get("date")), who, type(r, bn), String.valueOf(r.get("voucher")),
                    blank(r.get("debit")), blank(r.get("credit")), drCr(r.get("balance")));
                if (!split) continue;
                for (int i = 0; i < ds.size(); i++)
                    cashRow(t, k, Color.DARK_GRAY, i == ds.size() - 1, 18, "", name(k, ds.get(i)), "", drCr(ds.get(i).get("amount")), "", "", "");
            }
            BigDecimal closing = bd(rep.get("closing"));
            cashTotal(t, k, Reg.SUM, bn ? "চলতি মোট :" : "Current Total :", money(rep.get("totalDebit")), money(rep.get("totalCredit")), "");
            cashTotal(t, k, Reg.SUM, bn ? "জের টানা :" : "Balance c/d :", closing.signum() < 0 ? money(closing.abs()) : "", closing.signum() < 0 ? "" : money(closing), "");
            cashTotal(t, k, Reg.SUM, bn ? "মোট (প্রারম্ভিক জেরসহ) :" : "Total (with opening balance) :", money(rep.get("grandTotal")), money(rep.get("grandTotal")), "");
            cashTotal(t, k, Reg.GRAND, bn ? "সমাপনী জের :" : "Closing Balance :", "", "", drCr(closing));
            p.doc.add(t);
            return p.close();
        } catch (Exception e) {
            throw new ApiException("Could not create the PDF: " + e.getMessage());
        }
    }

    /** One voucher line, or one line of its details; the hairline comes only under the last line of a voucher. */
    private static void cashRow(PdfPTable t, PdfKit k, Color color, boolean last, float indent, String... v) {
        boolean detail = v[0].isEmpty();
        for (int i = 0; i < CASH.length; i++) {
            boolean right = i > 3 || detail && i == 3;
            PdfPCell c = registerCell(k, new Part(v[i], false, right ? R : L, 1, i == 1 ? indent : i == 6 ? 5.5f : i > 3 ? 1 : 6), CASH[i], REG_SIZE, color, false);
            c.setBorder(last ? Rectangle.BOTTOM : Rectangle.NO_BORDER);
            c.setBorderColor(REG_LINE);
            t.addCell(c);
        }
    }

    /** Banded line with its label across the first four columns, then the two totals and the balance. */
    private static void cashTotal(PdfPTable t, PdfKit k, Reg kind, String label, String debit, String credit, String balance) {
        boolean grand = kind == Reg.GRAND;
        Part[] parts = {new Part(label, true, R, 4, 8), new Part(debit, true, R, 1, 1), new Part(credit, true, R, 1, 1), new Part(balance, true, R, 1, 5.5f)};
        for (int i = 0; i < parts.length; i++) {
            float w = i == 0 ? CASH[0] + CASH[1] + CASH[2] + CASH[3] : CASH[i + 3];
            PdfPCell c = registerCell(k, parts[i], w, grand ? 8 : 7.3f, grand ? PdfKit.INK : Color.BLACK, true);
            c.setBorder(grand ? Rectangle.TOP | Rectangle.BOTTOM : Rectangle.TOP);
            c.setBorderColor(REG_RULE);
            c.setBackgroundColor(grand ? REG_HEAD : REG_BILL);
            t.addCell(c);
        }
    }

    private static String type(Map<String, Object> r, boolean bn) {
        String s = switch (String.valueOf(r.get("kind"))) {
            case "CONTRA" -> bn ? "কন্ট্রা" : "Contra";
            case "PAYMENT" -> bn ? "পরিশোধ" : "Payment";
            case "SHOP_PURCHASE" -> bn ? "পণ্য ক্রয়" : "Product buy";
            case "TO_OFFICE" -> bn ? "ক্যাশে জমা" : "To office";
            case "PETTY_CASH" -> bn ? "দোকানের খরচ" : "Shop expense";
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

    // ------------------------------------------------------------------ sales register
    private static final Color REG_HEAD = PdfKit.TINT, REG_RULE = new Color(0xA9, 0xB8, 0xCC), REG_LINE = new Color(0xE6, 0xE9, 0xEE), REG_BILL = new Color(0xF4, 0xF6, 0xFA);
    /** What a register row is: a bill's own line, one of its products or additions, its totals, or the totals of the whole report. */
    private enum Reg { BILL, ITEM, SUB, NET, SUM, GRAND }
    /** Column widths in points: date, bill no, particulars, quantity and its unit, rate, additional, gross amount. */
    private static final float[] REG = {46, 60, 196, 42, 24, 54, 60, 70};
    private static final int REG_COLS = REG.length, REG_LAST = REG_COLS - 1;
    private static final float REG_SIZE = 7.2f;

    /** From page 2 on: the company in italics, then report name and period. */
    private static final class RegisterMarks extends Marks {
        RegisterMarks(String title) { super(title); }
        @Override float footY() { return 42; }
        @Override void top(PdfContentByte cb, Document d) {
            try { text(cb, BaseFont.createFont(BaseFont.HELVETICA_OBLIQUE, BaseFont.WINANSI, false), 9, "MIM ENTERPRISE", d.left(), d.top() + (BanglaPdf.hasBengali(title) ? 19 : 17)); }
            catch (Exception e) { throw new ApiException("Could not create the PDF: " + e.getMessage()); }
            line(cb, title, 9, d.left(), d.top() + (BanglaPdf.hasBengali(title) ? 6 : 6.5f));
        }
    }

    /** Every bill with its items, additions, discount and net, one list by date and bill number, with the columns of the old software. */
    @SuppressWarnings("unchecked")
    static byte[] salesRegister(Map<String, Object> register, String mode, boolean bn) {
        try {
            String title = bn ? "বিক্রয় রেজিস্টার" : "Sales Register";
            if ("CREDIT".equalsIgnoreCase(mode)) title += bn ? " - বাকি বিক্রয়" : " - Credit sales";
            if ("CASH".equalsIgnoreCase(mode)) title += bn ? " - নগদ বিক্রয়" : " - Cash sales";
            String period = longDay(register.get("from")) + (bn ? " থেকে " : " to ") + longDay(register.get("to"));
            Page p = registerPage(title, period, bn);
            PdfKit k = p.k;

            PdfPTable t = new PdfPTable(REG);
            t.setWidthPercentage(100);
            t.setHeaderRows(1);
            String[] heads = bn
                ? new String[]{"তারিখ", "বিল নং", "বিবরণ", "পরিমাণ", "", "দর", "অতিরিক্ত", "মোট টাকা"}
                : new String[]{"Date", "Ref. No", "Particulars", "Qty", "", "Rate", "Additional", "Gross Amount"};
            for (int i = 0; i < REG_COLS; i++) {
                t.addCell(registerHead(k, heads[i], i < 3 ? L : R, REG[i], i < 3 ? 6 : i == 3 || i == REG_LAST ? 5.5f : i > 4 ? 1 : 0, bn));
            }

            List<Map<String, Object>> bills = ReportService.billsInOrder(register);
            if (bills.isEmpty()) row(t, k, Reg.ITEM, new Part(bn ? "কোনো বিক্রয় নেই" : "No sales", false, L, REG_COLS, 6));
            for (Map<String, Object> b : bills) {
                row(t, k, Reg.BILL, new Part(longDay(b.get("date")), true, L, 1, 6), new Part(String.valueOf(b.get("refNo")), true, L, 1, 6),
                    new Part(k.name((String) b.get("customerBn"), String.valueOf(b.get("customer"))), true, L, REG_COLS - 2, 6));
                for (Map<String, Object> l : (List<Map<String, Object>>) b.get("lines")) {
                    String unit = unit(k, l.get("unit"));
                    row(t, k, Reg.ITEM, new Part("", false, L, 2, 0), new Part(name(k, l), false, L, 1, 6), new Part(count(l.get("qty")), false, R, 1, 5.5f),
                        new Part(unit, false, L, 1, 2), new Part(money(l.get("rate")), false, R, 1, 1),
                        new Part("", false, L, 1, 0), new Part(money(l.get("amount")), false, R, 1, 5));
                }
                totalRow(t, k, Reg.SUB, bn ? "উপমোট :" : "Sub Total :", b.get("qty"), b.get("subTotal"));
                BigDecimal add = bd(b.get("transport")), less = bd(b.get("discount"));
                String plus = bn ? "যোগ:" : "Add:";
                if (b.get("lifting") == null) extraRow(t, k, plus, bn ? "পরিবহন ও উঠানো-নামানো" : "*Transport & Lifting", add, false);
                else {
                    BigDecimal lifting = bd(b.get("lifting"));
                    extraRow(t, k, plus, bn ? "পরিবহন" : "*Transport", add.subtract(lifting), false);
                    extraRow(t, k, plus, bn ? "উঠানো-নামানো" : "*Lifting", lifting, false);
                }
                Object by = b.get("discountBy");
                String minus = bn ? "বাদ:" : "Less:", who = by == null || by.toString().isBlank() ? "" : " (" + by + ")";
                BigDecimal onLines = bd(b.get("lineDiscount"));
                extraRow(t, k, minus, (bn ? "লাইনের ডিসকাউন্ট" : "Discount on lines") + who, onLines, true);
                extraRow(t, k, minus, (bn ? "ডিসকাউন্ট" : "Discount") + who, less.subtract(onLines), true);
                if (add.signum() != 0 || less.signum() != 0) totalRow(t, k, Reg.NET, bn ? "নিট মোট :" : "Net Total :", null, b.get("net"));
                PdfPCell gap = new PdfPCell();   // a little air between bills
                gap.setColspan(REG_COLS);
                gap.setFixedHeight(5);
                gap.setBorder(Rectangle.NO_BORDER);
                t.addCell(gap);
            }
            Map<String, Object> all = (Map<String, Object>) register.get("total");
            totalRow(t, k, Reg.SUM, bn ? "মোট যোগ :" : "Total Add :", null, all.get("transport"));
            totalRow(t, k, Reg.SUM, bn ? "মোট বাদ :" : "Total Less :", null, all.get("discount"));
            totalRow(t, k, Reg.GRAND, bn ? "সর্বমোট নিট :" : "Grand Net Total :", all.get("qty"), all.get("net"));
            p.doc.add(t);
            return p.close();
        } catch (Exception e) {
            throw new ApiException("Could not create the PDF: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ supplier-wise sales
    private static final String[] MONTHS_BN = {"জানুয়ারি", "ফেব্রুয়ারি", "মার্চ", "এপ্রিল", "মে", "জুন", "জুলাই", "আগস্ট", "সেপ্টেম্বর", "অক্টোবর", "নভেম্বর", "ডিসেম্বর"};
    private static final float[] SUPPLIER = {28, 236, 62, 72, 94, 60}, ITEMS = {28, 298, 72, 94, 60}, BILLS = {28, 54, 66, 206, 44, 52, 44, 58};

    /** The running title names the customer; it is left out where a customer starts, for the full heading stands there. */
    private static final class SupplierMarks extends Marks {
        private final java.util.Set<Integer> starts = new java.util.HashSet<>(List.of(1));
        private String customer = "";
        SupplierMarks(String title) { super(title); }
        @Override float footY() { return 42; }
        @Override void top(PdfContentByte cb, Document d) {
            if (starts.contains(cb.getPdfWriter().getPageNumber())) return;
            line(cb, customer, 9, d.left(), d.top() + 19);
            line(cb, title, 8, d.left(), d.top() + 6.5f);
        }
    }

    /** Each customer from a new page: suppliers, months, and with {@code details} every supplier's items and bill lines. */
    static byte[] supplierSales(List<SupplierSalesService.Customer> customers, LocalDate from, LocalDate to, boolean details, boolean bn) {
        try {
            String title = bn ? "সরবরাহকারী অনুযায়ী বিক্রয়" : "Supplier-wise Sales Report";
            String period = longDay(from) + (bn ? " থেকে " : " to ") + longDay(to);
            SupplierMarks marks = new SupplierMarks("MIM ENTERPRISE  |  " + title + "  |  " + period);
            Page p = new Page(new Document(PageSize.A4, 24, 19, 20, 62), bn, marks);
            PdfKit k = p.k;
            for (int n = 0; n < customers.size(); n++) {
                SupplierSalesService.Customer c = customers.get(n);
                if (n > 0) {
                    p.doc.setMargins(24, 19, 20, 62);
                    p.doc.newPage();
                    marks.starts.add(p.writer().getPageNumber());
                }
                p.doc.setMargins(24, 19, 50, 62);
                marks.customer = k.name(c.nameBn(), c.name());
                registerHeader(p, title, period);
                block(p, k.name(c.nameBn(), c.name()), true, 12, PdfKit.INK, 4, 2);
                block(p, (bn ? "কোড: " : "Code: ") + c.code() + (c.mobile() == null || c.mobile().isBlank() ? "" : (bn ? "   মোবাইল: " : "   Mobile: ") + c.mobile())
                    + (bn ? "   বিল: " : "   Bills: ") + c.bills(), false, 8.5f, Color.DARK_GRAY, 0, 4);

                PdfPTable t = grid(k, SUPPLIER, 2, bn ? new String[]{"নং", "সরবরাহকারী", "বিল", "পরিমাণ", "টাকা", "অংশ"}
                    : new String[]{"SL", "Supplier", "Bills", "Quantity", "Amount", "Share"});
                int i = 0;
                for (var s : c.suppliers())
                    gridRow(t, k, SUPPLIER, 2, String.valueOf(++i), supplier(s.name(), bn), String.valueOf(s.bills()), count(s.qty()), money(s.amount()), share(s.amount(), c.goods()));
                gridTotal(t, k, SUPPLIER, false, bn ? "পণ্যের মোট :" : "Goods Total :", String.valueOf(c.bills()), count(c.qty()), money(c.goods()), "100%");
                if (c.transport().signum() != 0) gridTotal(t, k, SUPPLIER, false, bn ? "যোগ: পরিবহন ও মাল উত্তোলন :" : "Add: Transport & Lifting :", "", "", money(c.transport()), "");
                if (c.returns().signum() != 0) gridTotal(t, k, SUPPLIER, false, bn ? "বাদ: বিক্রয় ফেরত :" : "Less: Sales Returns :", "", "", money(c.returns()), "");
                gridTotal(t, k, SUPPLIER, true, bn ? "নিট মোট :" : "Net Total :", "", "", money(c.net()), "");
                section(p, bn ? "সরবরাহকারীর সারাংশ" : "Supplier summary", t);
                if (c.suppliers().stream().mapToInt(SupplierSalesService.Supplier::bills).sum() > c.bills())
                    block(p, bn ? "এক বিলে একাধিক সরবরাহকারীর পণ্য থাকতে পারে, তাই সরবরাহকারীর বিলের যোগফল মোট বিলের চেয়ে বেশি।"
                        : "One bill can have goods of more than one supplier, so the suppliers' bills add up to more than the total.", false, 7, Color.DARK_GRAY, 3, 0);

                if (c.months().size() > 1) {
                    t = grid(k, SUPPLIER, 2, bn ? new String[]{"নং", "মাস", "বিল", "পরিমাণ", "টাকা", "অংশ"} : new String[]{"SL", "Month", "Bills", "Quantity", "Amount", "Share"});
                    i = 0;
                    for (var m : c.months())
                        gridRow(t, k, SUPPLIER, 2, String.valueOf(++i), (bn ? MONTHS_BN[m.month() - 1] : java.time.Month.of(m.month()).getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH)) + " " + m.year(),
                            String.valueOf(m.bills()), count(m.qty()), money(m.amount()), share(m.amount(), c.goods()));
                    gridTotal(t, k, SUPPLIER, true, bn ? "মোট :" : "Total :", String.valueOf(c.bills()), count(c.qty()), money(c.goods()), "100%");
                    section(p, bn ? "মাস অনুযায়ী বিক্রয়" : "Month-wise sales", t);
                }
                if (details) for (var s : c.suppliers()) supplierDetails(p, s, bn);
            }
            return p.close();
        } catch (Exception e) {
            throw new ApiException("Could not create the PDF: " + e.getMessage());
        }
    }

    private static void supplierDetails(Page p, SupplierSalesService.Supplier s, boolean bn) throws Exception {
        PdfKit k = p.k;
        String name = supplier(s.name(), bn);
        Map<String, List<SupplierSalesService.Line>> items = new java.util.LinkedHashMap<>();
        for (var l : s.lines()) items.computeIfAbsent(k.name(l.nameBn(), l.name()), x -> new java.util.ArrayList<>()).add(l);
        PdfPTable t = grid(k, ITEMS, 2, bn ? new String[]{"নং", "পণ্য", "পরিমাণ", "টাকা", "অংশ"} : new String[]{"SL", "Item", "Quantity", "Amount", "Share"});
        int i = 0;
        for (var e : items.entrySet().stream().sorted((a, b) -> SupplierSalesService.amount(b.getValue()).compareTo(SupplierSalesService.amount(a.getValue()))).toList())
            gridRow(t, k, ITEMS, 2, String.valueOf(++i), e.getKey(), count(SupplierSalesService.qty(e.getValue())), money(SupplierSalesService.amount(e.getValue())),
                share(SupplierSalesService.amount(e.getValue()), s.amount()));
        gridTotal(t, k, ITEMS, true, bn ? "মোট :" : "Total :", count(s.qty()), money(s.amount()), "100%");
        section(p, name + (bn ? " - পণ্য অনুযায়ী" : " - Item-wise"), t);

        t = grid(k, BILLS, 4, bn ? new String[]{"নং", "তারিখ", "বিল নং", "বিবরণ", "পরিমাণ", "দর", "ডিসকাউন্ট", "টাকা"}
            : new String[]{"SL", "Date", "Bill No", "Particulars", "Qty", "Rate", "Discount", "Amount"});
        i = 0;
        for (var l : s.lines())
            gridRow(t, k, BILLS, 4, String.valueOf(++i), longDay(l.date()), l.billNo(), k.name(l.nameBn(), l.name()), count(l.qty()), money(l.rate()), blank(l.discount()), money(l.amount()));
        gridTotal(t, k, BILLS, true, bn ? "মোট :" : "Total :", count(s.qty()), "", blank(s.lines().stream().map(SupplierSalesService.Line::discount).reduce(BigDecimal.ZERO, BigDecimal::add)), money(s.amount()));
        section(p, name + (bn ? " - বিল অনুযায়ী" : " - Bill-wise"), t);
    }

    private static String supplier(String name, boolean bn) { return !name.equals(SupplierSalesService.NO_SUPPLIER) ? name : bn ? "সরবরাহকারী নেই" : "No supplier"; }

    private static String share(BigDecimal part, BigDecimal whole) {
        return whole.signum() == 0 ? "" : part.multiply(BigDecimal.valueOf(100)).divide(whole, 2, java.math.RoundingMode.HALF_UP) + "%";
    }

    /** A heading and its table. A short table stays whole on one page; a long one starts here only with room for a few rows. */
    private static void section(Page p, String text, PdfPTable t) throws Exception {
        float room = p.writer().getVerticalPosition(false) - p.doc.bottom();
        if (room < (t.size() <= 16 ? t.getTotalHeight() + 32 : 90)) p.doc.newPage();
        block(p, text, true, 9.5f, PdfKit.INK, 11, 4);
        p.doc.add(t);
    }

    /** One line across the page. In a table, because a Bangla line is a picture and keeps no space around it otherwise. */
    private static void block(Page p, String text, boolean bold, float size, Color color, float before, float after) throws Exception {
        PdfPTable t = new PdfPTable(1);
        t.setWidthPercentage(100);
        PdfPCell c = p.k.cell(text, bold, size, color, L, p.k.pageWidth(), 0);
        c.setBorder(Rectangle.NO_BORDER);
        t.addCell(c);
        t.setSpacingBefore(before);
        t.setSpacingAfter(after);
        p.doc.add(t);
    }

    /** A table with its head; the first {@code left} columns are text, the rest figures. */
    private static PdfPTable grid(PdfKit k, float[] w, int left, String[] heads) throws Exception {
        PdfPTable t = new PdfPTable(w);
        t.setTotalWidth(k.pageWidth());   // so the height is known before the table is placed
        t.setWidthPercentage(100);
        t.setHeaderRows(1);
        for (int i = 0; i < w.length; i++) t.addCell(registerHead(k, heads[i], i < left ? L : R, w[i], 6, k.bn()));
        return t;
    }

    private static void gridRow(PdfPTable t, PdfKit k, float[] w, int left, String... v) {
        for (int i = 0; i < w.length; i++) {
            PdfPCell c = registerCell(k, new Part(v[i], false, i < left ? L : R, 1, 6), w[i], i == left - 1 ? oneLine(v[i], w[i] - 9) : REG_SIZE, Color.BLACK, false);
            c.setBorder(Rectangle.BOTTOM);
            c.setBorderColor(REG_LINE);
            t.addCell(c);
        }
    }

    /** Banded line: the label over the columns that have no figure of their own, then the figures. */
    private static void gridTotal(PdfPTable t, PdfKit k, float[] w, boolean grand, String label, String... v) {
        int span = w.length - v.length;
        for (int i = 0; i <= v.length; i++) {
            float width = 0;
            if (i == 0) for (int j = 0; j < span; j++) width += w[j]; else width = w[span + i - 1];
            PdfPCell c = registerCell(k, new Part(i == 0 ? label : v[i - 1], true, R, i == 0 ? span : 1, 6), width, grand ? 7.8f : 7.3f, grand ? PdfKit.INK : Color.BLACK, true);
            c.setBorder(grand ? Rectangle.TOP | Rectangle.BOTTOM : Rectangle.TOP);
            c.setBorderColor(REG_RULE);
            c.setBackgroundColor(grand ? REG_HEAD : REG_BILL);
            t.addCell(c);
        }
    }

    private static String longDay(Object day) { return LocalDate.parse(day.toString()).format(LONG_DAY); }

    /** "Pcs", "Ft" as the old software wrote them; the Bangla word in Bangla. */
    private static String unit(PdfKit k, Object unit) {
        if (unit == null || unit.toString().isBlank()) return "";
        String s = k.qty(BigDecimal.ONE, unit.toString()).substring(1).trim();
        return BanglaPdf.hasBengali(s) || s.isEmpty() ? s : s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1).toLowerCase(Locale.ROOT);
    }

    /** An A4 page with the register's heading; later pages carry only the running title. */
    private static Page registerPage(String title, String period, boolean bn) throws Exception {
        Page p = new Page(new Document(PageSize.A4, 24, 19, 20, 62), bn, new RegisterMarks(title + "    " + period));
        p.doc.setMargins(24, 19, 50, 62);   // from page 2 on: room for the running title only
        registerHeader(p, title, period);
        return p;
    }

    private static PdfPCell registerHead(PdfKit k, String text, int align, float w, float pad, boolean bn) {
        PdfPCell c = k.cell(text, true, 7, PdfKit.INK, align, w, bn ? 1 : 2);
        c.setPaddingLeft(align == L ? pad : 0);
        c.setPaddingRight(align == R ? pad : 0);
        c.setNoWrap(!bn);
        c.setMinimumHeight(20);
        c.setBackgroundColor(REG_HEAD);
        c.setBorder(Rectangle.TOP | Rectangle.BOTTOM);
        c.setBorderWidth(0.5f);
        c.setBorderColor(REG_RULE);
        return c;
    }

    /** Company and address on the left, report name and period on the right, one thin rule below. */
    private static void registerHeader(Page p, String name, String period) throws Exception {
        PdfKit k = p.k;
        float[] w = {332, 220};
        PdfPTable t = new PdfPTable(w);
        t.setWidthPercentage(100);
        String[][] rows = {{"MIM ENTERPRISE", name}, {"1 No. City Corporation Market. Kawran Bazar, Tejgoan, Dhaka-1215.", period}};
        for (int i = 0; i < 2; i++) for (int j = 0; j < 2; j++) {
            PdfPCell c = k.cell(rows[i][j], i == 0, i > 0 ? 8.5f : j == 0 ? 15 : 12, i == 0 ? PdfKit.INK : Color.DARK_GRAY, j == 0 ? L : R, w[j], 2);
            c.setPaddingLeft(0);
            c.setPaddingRight(0);
            c.setMinimumHeight(i == 0 ? 22 : 15);
            c.setVerticalAlignment(Element.ALIGN_BOTTOM);
            c.setBorder(Rectangle.NO_BORDER);
            t.addCell(c);
        }
        PdfPCell rule = new PdfPCell();
        rule.setColspan(2);
        rule.setFixedHeight(6);
        rule.setBorder(Rectangle.BOTTOM);
        rule.setBorderWidthBottom(0.5f);
        rule.setBorderColor(REG_RULE);
        t.addCell(rule);
        t.setSpacingAfter(7);
        p.doc.add(t);
    }

    /** One cell of a register row; {@code pad} is the space on the side the text is aligned to. */
    private record Part(String text, boolean bold, int align, int span, float pad) {}

    /** The size at which a product name stays on one line: the usual one, smaller only for a very long name. */
    private static float oneLine(String text, float width) {
        float w = BanglaPdf.hasBengali(text) ? BanglaPdf.width(text, false, REG_SIZE)
            : com.lowagie.text.FontFactory.getFont(com.lowagie.text.FontFactory.HELVETICA).getCalculatedBaseFont(true).getWidthPoint(text, REG_SIZE);
        return w <= width ? REG_SIZE : REG_SIZE * width / w;
    }

    /** The text cell of a register row, spacing only; borders and fill are up to the caller. */
    private static PdfPCell registerCell(PdfKit k, Part x, float w, float size, Color color, boolean band) {
        PdfPCell c = k.cell(x.text(), x.bold(), size, color, x.align(), w, 0);
        c.setLeading(9.2f, 0);
        c.setPaddingTop((BanglaPdf.hasBengali(x.text()) ? 3 : 1) + (band ? 1.5f : 0));
        c.setPaddingBottom(band ? 4.5f : 3);
        c.setPaddingLeft(x.align() == L ? x.pad() : 0);
        c.setPaddingRight(x.align() == R ? x.pad() : 0);
        c.setNoWrap(x.align() == R);
        c.setVerticalAlignment(Element.ALIGN_TOP);
        c.setMinimumHeight(13.5f);
        c.setColspan(x.span());
        c.setBorderWidth(0.5f);
        return c;
    }

    /** A register row: bills stand out on a pale band, products have only a hairline between them, totals sit under a rule. */
    private static void row(PdfPTable t, PdfKit k, Reg kind, Part... parts) {
        boolean band = kind == Reg.BILL || kind == Reg.SUM || kind == Reg.GRAND;
        int col = 0;
        for (Part x : parts) {
            float w = 0;
            for (int i = col; i < col + x.span(); i++) w += REG[i];
            boolean product = col == 2 && x.span() == 1 && !x.bold();
            float size = product ? oneLine(x.text(), w - x.pad() - 3) : kind == Reg.GRAND ? 8 : x.bold() ? 7.3f : REG_SIZE;
            PdfPCell c = registerCell(k, x, w, size, kind == Reg.BILL || kind == Reg.NET || kind == Reg.GRAND ? PdfKit.INK : Color.BLACK, band);
            if (product) c.setNoWrap(true);
            c.setBorder(switch (kind) {
                case BILL, SUM -> Rectangle.TOP;
                case ITEM -> Rectangle.BOTTOM;
                case GRAND -> Rectangle.TOP | Rectangle.BOTTOM;
                case SUB -> col >= 3 ? Rectangle.TOP : Rectangle.NO_BORDER;   // the rule stands over the figures only
                case NET -> col == REG_LAST ? Rectangle.TOP | Rectangle.BOTTOM : Rectangle.NO_BORDER;
            });
            if (band) c.setBackgroundColor(kind == Reg.GRAND ? REG_HEAD : REG_BILL);
            c.setBorderColor(kind == Reg.ITEM ? REG_LINE : REG_RULE);
            t.addCell(c);
            col += x.span();
        }
    }

    private static void totalRow(PdfPTable t, PdfKit k, Reg kind, String label, Object qty, Object amount) {
        row(t, k, kind, new Part(label, true, R, 3, 8), new Part(qty == null ? "" : count(qty), true, R, 1, 5.5f),
            new Part("", false, L, 3, 0), new Part(money(amount), true, R, 1, 5.5f));
    }

    /** "Add: *Transport & Lifting" or "Less: Discount (by)" with its amount under Additional; nothing when the amount is zero. */
    private static void extraRow(PdfPTable t, PdfKit k, String sign, String label, BigDecimal amount, boolean less) {
        if (amount.signum() == 0) return;
        row(t, k, Reg.ITEM, new Part(sign + " " + label, false, R, 3, 8), new Part("", false, L, 3, 0),
            new Part((less ? "-" : "") + money(amount), false, R, 1, 1), new Part(money(amount), false, R, 1, 5));
    }
}
