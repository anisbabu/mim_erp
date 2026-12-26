package com.mim.erp.accounting;

import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfWriter;
import com.mim.erp.common.ApiException;
import com.mim.erp.common.PdfKit;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * PDF versions of the financial statements and the trial balance, in English or Bangla.
 * They render the same row lists the screen shows, so the two can never disagree.
 */
final class StatementPdf {

    private static final DateTimeFormatter D = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final NumberFormat MONEY = NumberFormat.getNumberInstance(new Locale("en", "IN"));
    static {
        MONEY.setMinimumFractionDigits(2);
        MONEY.setMaximumFractionDigits(2);
    }

    private static final List<String[]> POLICIES = List.of(
        new String[]{"Basis of preparation: these statements are prepared on the accrual basis in accordance with IFRS presentation requirements (IAS 1) and a double-entry ledger.",
                     "প্রস্তুতির ভিত্তি: এই বিবরণী আইএফআরএস উপস্থাপনা (আইএএস ১) অনুসারে এবং দ্বি-এন্ট্রি খতিয়ানের ভিত্তিতে প্রস্তুত।"},
        new String[]{"Inventories are measured at cost on a first-in, first-out (FIFO) basis (IAS 2).",
                     "মজুদ পণ্য ফিফো ভিত্তিতে ক্রয়মূল্যে পরিমাপ করা হয় (আইএএস ২)।"},
        new String[]{"Property, plant and equipment is carried at cost less accumulated depreciation; depreciation is straight-line over the useful life (IAS 16).",
                     "সম্পত্তি, স্থাপনা ও যন্ত্রপাতি ক্রয়মূল্য বাদ সঞ্চিত অবচয়ে দেখানো হয়; অবচয় সরলরেখা পদ্ধতিতে (আইএএস ১৬)।"},
        new String[]{"The cash flow statement uses the indirect method (IAS 7). Cash and cash equivalents are cash in hand, petty cash and bank balances.",
                     "নগদ প্রবাহ বিবরণীতে পরোক্ষ পদ্ধতি ব্যবহৃত (আইএএস ৭)। নগদ ও নগদ সমতুল্য হলো হাতে নগদ, খুচরা নগদ ও ব্যাংক জের।"},
        new String[]{"Amounts are stated in Bangladeshi Taka (BDT). Figures in brackets are deductions or negative balances.",
                     "অঙ্ক বাংলাদেশি টাকায়। বন্ধনীর অঙ্ক বিয়োগ বা ঋণাত্মক জের।"});

    private StatementPdf() {}

    // ------------------------------------------------------------------ helpers
    private static String money(Object o) {
        if (o == null) return "";
        BigDecimal v = o instanceof BigDecimal b ? b : new BigDecimal(o.toString());
        if (v.abs().compareTo(new BigDecimal("0.005")) < 0) return "-";
        String s = MONEY.format(v.abs());
        return v.signum() < 0 ? "(" + s + ")" : s;
    }

    private static String date(Object o) {
        return o == null ? "" : LocalDate.parse(o.toString()).format(D);
    }

    private static String pick(boolean bn, Object en, Object bnText) {
        String b = bnText == null ? "" : bnText.toString();
        return bn && !b.isBlank() ? b : String.valueOf(en);
    }

    private static final class Ctx {
        final Document doc; final PdfWriter writer; final PdfKit kit; final ByteArrayOutputStream out = new ByteArrayOutputStream();
        Ctx(Rectangle page, boolean bn) throws Exception { this(page, bn, 40); }
        Ctx(Rectangle page, boolean bn, float side) throws Exception {
            doc = new Document(page, side, side, 40, 46);
            writer = PdfWriter.getInstance(doc, out);
            writer.setPageEvent(new Footer());
            doc.open();
            kit = new PdfKit(bn, doc, writer);
        }
        byte[] close() { doc.close(); return out.toByteArray(); }
    }

    /** "Page n" and the print date at the bottom of every page. */
    private static final class Footer extends PdfPageEventHelper {
        /** Taken once, so every page of a document shows the same time. */
        private final String printed = "ARMR TECH printed " + java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Dhaka"))
            .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy 'on' hh:mm a", java.util.Locale.ENGLISH));

        @Override public void onEndPage(PdfWriter w, Document d) {
            try {
                BaseFont f = BaseFont.createFont(BaseFont.HELVETICA, BaseFont.WINANSI, false);
                PdfContentByte cb = w.getDirectContent();
                cb.beginText();
                cb.setFontAndSize(f, 8);
                cb.setColorFill(Color.BLACK);
                cb.showTextAligned(Element.ALIGN_LEFT, printed, d.left(), 24, 0);
                cb.showTextAligned(Element.ALIGN_RIGHT, "Page " + w.getPageNumber(), d.right(), 24, 0);
                cb.endText();
            } catch (Exception ignored) { }
        }
    }

    private static void header(Ctx x, String name, String period, String sub) throws Exception {
        PdfKit k = x.kit;
        x.doc.add(k.para("MIM ENTERPRISE", true, false, 16, Color.BLACK, Element.ALIGN_CENTER, 0, 2));
        x.doc.add(k.para(name, true, false, 12, Color.BLACK, Element.ALIGN_CENTER, 0, 2));
        x.doc.add(k.para(period, false, false, 9, Color.BLACK, Element.ALIGN_CENTER, 0, sub == null ? 6 : 1));
        if (sub != null) x.doc.add(k.para(sub, false, true, 8, Color.BLACK, Element.ALIGN_CENTER, 0, 6));
    }

    /** Statement cell: no side borders; optional top rule and bottom rule (grand totals get a heavy one). */
    private static PdfPCell cell(PdfKit k, String text, boolean bold, int align, float w, float padLeft, float top, float bottom, float gridBottom) {
        PdfPCell c = k.cell(text, bold, 9, Color.BLACK, align, w, 2.5f);
        c.setBorder(Rectangle.NO_BORDER);
        if (padLeft > 0) c.setPaddingLeft(padLeft);
        if (top > 0) { c.enableBorderSide(Rectangle.TOP); c.setBorderWidthTop(top); c.setBorderColorTop(Color.BLACK); }
        if (bottom > 0) { c.enableBorderSide(Rectangle.BOTTOM); c.setBorderWidthBottom(bottom); c.setBorderColorBottom(Color.BLACK); }
        else if (gridBottom > 0) { c.enableBorderSide(Rectangle.BOTTOM); c.setBorderWidthBottom(gridBottom); c.setBorderColorBottom(new Color(225, 225, 225)); }
        return c;
    }

    private static PdfPCell head(PdfKit k, String text, int align, float w) {
        PdfPCell c = k.cell(text, true, 8, PdfKit.INK, align, w, 3);
        c.setBackgroundColor(PdfKit.TINT);
        c.setBorder(Rectangle.BOTTOM);
        c.setBorderWidthBottom(1.5f);
        c.setBorderColorBottom(Color.BLACK);
        return c;
    }

    // ------------------------------------------------------------------ IFRS statements (financial position, P&L, cash flows)
    @SuppressWarnings("unchecked")
    static byte[] statement(Map<String, Object> s, boolean bn, boolean positionDate) {
        try {
            Ctx x = new Ctx(com.lowagie.text.PageSize.A4, bn);
            PdfKit k = x.kit;
            String title = pick(bn, s.get("title"), titleBn(String.valueOf(s.get("title"))));
            String period = positionDate
                ? (bn ? "তারিখ অনুযায়ী " : "As at ") + date(s.get("to"))
                : (bn ? "সমাপ্ত বছরের জন্য " : "For the year ended ") + date(s.get("to"));
            header(x, title, period, null);

            boolean cmp = s.get("priorYearName") != null;
            float[] ratio = cmp ? new float[]{5.2f, 0.7f, 1.7f, 1.7f} : new float[]{6.4f, 0.8f, 2f};
            float[] w = k.cols(ratio);
            PdfPTable t = new PdfPTable(ratio);
            t.setWidthPercentage(100);
            t.setHeaderRows(1);
            t.addCell(head(k, bn ? "বিবরণ" : "Particulars", Element.ALIGN_LEFT, w[0]));
            t.addCell(head(k, bn ? "টীকা" : "Note", Element.ALIGN_CENTER, w[1]));
            t.addCell(head(k, String.valueOf(s.get("yearName")), Element.ALIGN_RIGHT, w[2]));
            if (cmp) t.addCell(head(k, String.valueOf(s.get("priorYearName")), Element.ALIGN_RIGHT, w[3]));

            for (Map<String, Object> r : (List<Map<String, Object>>) s.get("rows")) {
                String kind = (String) r.get("kind");
                if ("gap".equals(kind)) {
                    PdfPCell g = new PdfPCell(new com.lowagie.text.Phrase(" "));
                    g.setColspan(ratio.length); g.setBorder(Rectangle.NO_BORDER); g.setFixedHeight(8);
                    t.addCell(g);
                    continue;
                }
                boolean heading = "heading".equals(kind), sub = "subtotal".equals(kind), tot = "total".equals(kind);
                boolean bold = heading || sub || tot;
                float top = sub || tot ? 0.8f : 0, bottom = tot ? 2f : 0, grid = bold ? 0 : 0.4f;
                String label = pick(bn, r.get("label"), r.get("labelBn"));
                t.addCell(cell(k, label, bold, Element.ALIGN_LEFT, w[0], heading || sub || tot ? 0 : 14, top, bottom, grid));
                t.addCell(cell(k, r.get("note") == null ? "" : r.get("note").toString(), false, Element.ALIGN_CENTER, w[1], 0, top, bottom, grid));
                t.addCell(cell(k, heading ? "" : money(r.get("amount")), bold, Element.ALIGN_RIGHT, w[2], 0, top, bottom, grid));
                if (cmp) t.addCell(cell(k, heading ? "" : money(r.get("prior")), bold, Element.ALIGN_RIGHT, w[3], 0, top, bottom, grid));
            }
            x.doc.add(t);

            List<Map<String, Object>> notes = (List<Map<String, Object>>) s.get("notes");
            if (!notes.isEmpty()) {
                x.doc.add(k.para(bn ? "আর্থিক বিবরণীর টীকা" : "Notes to the financial statements", true, false, 10, Color.BLACK, Element.ALIGN_LEFT, 14, 4));
                float[] nr = cmp ? new float[]{6.4f, 1.7f, 1.7f} : new float[]{8.2f, 2f};
                float[] nw = k.cols(nr);
                for (Map<String, Object> n : notes) {
                    x.doc.add(k.para(n.get("no") + ". " + pick(bn, n.get("title"), n.get("titleBn")), true, false, 9, Color.BLACK, Element.ALIGN_LEFT, 6, 2));
                    PdfPTable nt = new PdfPTable(nr);
                    nt.setWidthPercentage(100);
                    nt.setKeepTogether(true);
                    for (Map<String, Object> a : (List<Map<String, Object>>) n.get("accounts")) {
                        String code = a.get("code") == null || a.get("code").toString().isBlank() ? "" : a.get("code") + "  ";
                        nt.addCell(cell(k, code + pick(bn, a.get("name"), a.get("nameBn")), false, Element.ALIGN_LEFT, nw[0], 14, 0, 0, 0.4f));
                        nt.addCell(cell(k, money(a.get("amount")), false, Element.ALIGN_RIGHT, nw[1], 0, 0, 0, 0.4f));
                        if (cmp) nt.addCell(cell(k, money(a.get("prior")), false, Element.ALIGN_RIGHT, nw[2], 0, 0, 0, 0.4f));
                    }
                    x.doc.add(nt);
                }
            }

            x.doc.add(k.para(bn ? "গুরুত্বপূর্ণ হিসাব নীতি" : "Significant accounting policies", true, false, 9, Color.BLACK, Element.ALIGN_LEFT, 14, 3));
            int i = 1;
            for (String[] p : POLICIES)
                x.doc.add(k.para(i++ + ". " + (bn ? p[1] : p[0]), false, false, 8, Color.DARK_GRAY, Element.ALIGN_LEFT, 0, 2));
            return x.close();
        } catch (Exception e) {
            throw new ApiException("Could not create the PDF: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ statement of changes in equity
    @SuppressWarnings("unchecked")
    static byte[] equity(Map<String, Object> s, boolean bn) {
        try {
            Ctx x = new Ctx(com.lowagie.text.PageSize.A4, bn);
            PdfKit k = x.kit;
            header(x, pick(bn, s.get("title"), titleBn(String.valueOf(s.get("title")))),
                (bn ? "সমাপ্ত বছরের জন্য " : "For the year ended ") + date(s.get("to")), null);
            List<String> cols = (List<String>) s.get(bn ? "columnsBn" : "columns");
            float[] ratio = {4.6f, 1.8f, 1.8f, 1.8f};
            float[] w = k.cols(ratio);
            PdfPTable t = new PdfPTable(ratio);
            t.setWidthPercentage(100);
            t.addCell(head(k, bn ? "বিবরণ" : "Particulars", Element.ALIGN_LEFT, w[0]));
            for (int i = 0; i < 3; i++) t.addCell(head(k, cols.get(i), Element.ALIGN_RIGHT, w[i + 1]));
            for (Map<String, Object> r : (List<Map<String, Object>>) s.get("rows")) {
                boolean tot = "total".equals(r.get("kind"));
                t.addCell(cell(k, pick(bn, r.get("label"), r.get("labelBn")), tot, Element.ALIGN_LEFT, w[0], tot ? 0 : 14, tot ? 0.8f : 0, tot ? 2f : 0, tot ? 0 : 0.4f));
                List<Object> vals = (List<Object>) r.get("values");
                for (int i = 0; i < 3; i++)
                    t.addCell(cell(k, money(vals.get(i)), tot, Element.ALIGN_RIGHT, w[i + 1], 0, tot ? 0.8f : 0, tot ? 2f : 0, tot ? 0 : 0.4f));
            }
            x.doc.add(t);
            return x.close();
        } catch (Exception e) {
            throw new ApiException("Could not create the PDF: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ trial balance (landscape)
    @SuppressWarnings("unchecked")
    static byte[] trialBalance(Map<String, Object> tb, boolean bn) {
        try {
            Ctx x = new Ctx(com.lowagie.text.PageSize.A4.rotate(), bn);
            PdfKit k = x.kit;
            header(x, bn ? "রেওয়ামিল" : "Trial balance",
                (bn ? "সমাপ্ত বছরের জন্য " : "For the year ended ") + date(tb.get("to")), null);
            float[] ratio = {1.1f, 4.2f, 1.4f, 1.4f, 1.4f, 1.4f, 1.4f, 1.4f};
            float[] w = k.cols(ratio);
            PdfPTable t = new PdfPTable(ratio);
            t.setWidthPercentage(100);
            t.setHeaderRows(1);
            String[] heads = bn
                ? new String[]{"কোড", "খতিয়ান", "প্রারম্ভিক ডেবিট", "প্রারম্ভিক ক্রেডিট", "লেনদেন ডেবিট", "লেনদেন ক্রেডিট", "সমাপনী ডেবিট", "সমাপনী ক্রেডিট"}
                : new String[]{"Code", "Ledger", "Opening Dr", "Opening Cr", "Movement Dr", "Movement Cr", "Closing Dr", "Closing Cr"};
            for (int i = 0; i < 8; i++) t.addCell(head(k, heads[i], i < 2 ? Element.ALIGN_LEFT : Element.ALIGN_RIGHT, w[i]));
            String[] keys = {"opening_debit", "opening_credit", "period_debit", "period_credit", "closing_debit", "closing_credit"};
            for (Map<String, Object> r : (List<Map<String, Object>>) tb.get("rows")) {
                boolean zero = true;
                for (String key : keys) if (new BigDecimal(r.get(key).toString()).signum() != 0) { zero = false; break; }
                if (zero) continue;
                t.addCell(cell(k, String.valueOf(r.get("code")), false, Element.ALIGN_LEFT, w[0], 0, 0, 0, 0.4f));
                t.addCell(cell(k, pick(bn, r.get("name"), r.get("name_bn")), false, Element.ALIGN_LEFT, w[1], 0, 0, 0, 0.4f));
                for (int i = 0; i < 6; i++) t.addCell(cell(k, money(r.get(keys[i])), false, Element.ALIGN_RIGHT, w[i + 2], 0, 0, 0, 0.4f));
            }
            String[] totals = {"openingDebit", "openingCredit", "periodDebit", "periodCredit", "closingDebit", "closingCredit"};
            PdfPCell lab = cell(k, bn ? "মোট" : "Total", true, Element.ALIGN_LEFT, w[0] + w[1], 0, 0.8f, 2f, 0);
            lab.setColspan(2);
            t.addCell(lab);
            for (int i = 0; i < 6; i++) t.addCell(cell(k, money(tb.get(totals[i])), true, Element.ALIGN_RIGHT, w[i + 2], 0, 0.8f, 2f, 0));
            x.doc.add(t);
            return x.close();
        } catch (Exception e) {
            throw new ApiException("Could not create the PDF: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ general ledger (account statement)
    @SuppressWarnings("unchecked")
    static byte[] ledger(Map<String, Object> gl, boolean bn) {
        try {
            Ctx x = new Ctx(com.lowagie.text.PageSize.A4, bn);
            PdfKit k = x.kit;
            Map<String, Object> a = (Map<String, Object>) gl.get("account");
            header(x, (bn ? "খতিয়ান: " : "General ledger: ") + a.get("code") + " · " + pick(bn, a.get("name"), a.get("name_bn")),
                date(gl.get("from")) + " – " + date(gl.get("to")), null);
            float[] ratio = {1.3f, 1.8f, 4f, 1.6f, 1.6f, 1.8f};
            float[] w = k.cols(ratio);
            PdfPTable t = new PdfPTable(ratio);
            t.setWidthPercentage(100);
            t.setHeaderRows(1);
            String[] heads = bn
                ? new String[]{"তারিখ", "ভাউচার", "বিবরণ", "ডেবিট", "ক্রেডিট", "জের"}
                : new String[]{"Date", "Voucher", "Narration", "Debit", "Credit", "Balance"};
            for (int i = 0; i < 6; i++) t.addCell(head(k, heads[i], i < 3 ? Element.ALIGN_LEFT : Element.ALIGN_RIGHT, w[i]));
            PdfPCell ob = cell(k, bn ? "প্রারম্ভিক জের" : "Opening balance", true, Element.ALIGN_LEFT, w[0] + w[1] + w[2] + w[3] + w[4], 0, 0, 0, 0.4f);
            ob.setColspan(5);
            t.addCell(ob);
            t.addCell(cell(k, drCr(gl.get("openingBalance")), true, Element.ALIGN_RIGHT, w[5], 0, 0, 0, 0.4f));
            for (Map<String, Object> r : (List<Map<String, Object>>) gl.get("rows")) {
                t.addCell(cell(k, date(r.get("date")), false, Element.ALIGN_LEFT, w[0], 0, 0, 0, 0.4f));
                t.addCell(cell(k, String.valueOf(r.get("entryNo")), false, Element.ALIGN_LEFT, w[1], 0, 0, 0, 0.4f));
                t.addCell(cell(k, r.get("narration") == null ? "" : r.get("narration").toString(), false, Element.ALIGN_LEFT, w[2], 0, 0, 0, 0.4f));
                t.addCell(cell(k, money(r.get("debit")), false, Element.ALIGN_RIGHT, w[3], 0, 0, 0, 0.4f));
                t.addCell(cell(k, money(r.get("credit")), false, Element.ALIGN_RIGHT, w[4], 0, 0, 0, 0.4f));
                t.addCell(cell(k, drCr(r.get("balance")), false, Element.ALIGN_RIGHT, w[5], 0, 0, 0, 0.4f));
            }
            PdfPCell lab = cell(k, bn ? "মোট / সমাপনী জের" : "Total / closing balance", true, Element.ALIGN_LEFT, w[0] + w[1] + w[2], 0, 0.8f, 2f, 0);
            lab.setColspan(3);
            t.addCell(lab);
            t.addCell(cell(k, money(gl.get("totalDebit")), true, Element.ALIGN_RIGHT, w[3], 0, 0.8f, 2f, 0));
            t.addCell(cell(k, money(gl.get("totalCredit")), true, Element.ALIGN_RIGHT, w[4], 0, 0.8f, 2f, 0));
            t.addCell(cell(k, closingBalanceText(gl, bn), true, Element.ALIGN_RIGHT, w[5], 0, 0.8f, 2f, 0));
            x.doc.add(t);
            return x.close();
        } catch (Exception e) {
            throw new ApiException("Could not create the PDF: " + e.getMessage());
        }
    }

    /** Signed running balance as "1,234.00 Dr" / "1,234.00 Cr". */
    private static String drCr(Object o) {
        BigDecimal v = o instanceof BigDecimal b ? b : new BigDecimal(String.valueOf(o));
        if (v.abs().compareTo(new BigDecimal("0.005")) < 0) return "-";
        return MONEY.format(v.abs()) + (v.signum() > 0 ? " Dr" : " Cr");
    }

    /** The ledger's closing balance, called out as fully settled (not a bare "-") when it nets to zero
     *  after real activity (both a party's party-statement and the plain general ledger use this). */
    private static String closingBalanceText(Map<String, Object> gl, boolean bn) {
        BigDecimal closing = gl.get("closingBalance") instanceof BigDecimal b ? b : new BigDecimal(String.valueOf(gl.get("closingBalance")));
        BigDecimal debit = gl.get("totalDebit") instanceof BigDecimal b ? b : new BigDecimal(String.valueOf(gl.get("totalDebit")));
        BigDecimal credit = gl.get("totalCredit") instanceof BigDecimal b ? b : new BigDecimal(String.valueOf(gl.get("totalCredit")));
        boolean settled = closing.abs().compareTo(new BigDecimal("0.005")) < 0 && (debit.signum() > 0 || credit.signum() > 0);
        return settled ? "0.00  " + (bn ? "সম্পূর্ণ পরিশোধিত" : "Fully paid") : drCr(gl.get("closingBalance"));
    }

    // ------------------------------------------------------------------ all customers / all suppliers, one line each
    @SuppressWarnings("unchecked")
    static byte[] parties(Map<String, Object> rep, boolean bn) {
        try {
            boolean cust = "CUSTOMER".equals(rep.get("partyType"));
            Ctx x = new Ctx(com.lowagie.text.PageSize.A4, bn);
            PdfKit k = x.kit;
            header(x, (bn ? "পার্টি স্টেটমেন্ট: " : "Party statement: ")
                    + (cust ? (bn ? "সকল গ্রাহক" : "All Customers") : (bn ? "সকল সরবরাহকারী" : "All Suppliers")),
                date(rep.get("from")) + " – " + date(rep.get("to")), null);
            float[] ratio = {1.3f, 3.6f, 1.9f, 1.6f, 1.6f, 1.9f};
            float[] w = k.cols(ratio);
            PdfPTable t = new PdfPTable(ratio);
            t.setWidthPercentage(100);
            t.setHeaderRows(1);
            String[] heads = bn
                ? new String[]{"কোড", cust ? "গ্রাহক" : "সরবরাহকারী", "প্রারম্ভিক জের", "ডেবিট", "ক্রেডিট", "সমাপনী জের"}
                : new String[]{"Code", cust ? "Customer" : "Supplier", "Opening", "Debit", "Credit", "Closing"};
            for (int i = 0; i < 6; i++) t.addCell(head(k, heads[i], i < 2 ? Element.ALIGN_LEFT : Element.ALIGN_RIGHT, w[i]));
            for (Map<String, Object> r : (List<Map<String, Object>>) rep.get("rows")) {
                t.addCell(cell(k, String.valueOf(r.get("code")), false, Element.ALIGN_LEFT, w[0], 0, 0, 0, 0.4f));
                t.addCell(cell(k, pick(bn, r.get("name"), r.get("nameBn")), false, Element.ALIGN_LEFT, w[1], 0, 0, 0, 0.4f));
                t.addCell(cell(k, drCr(r.get("opening")), false, Element.ALIGN_RIGHT, w[2], 0, 0, 0, 0.4f));
                t.addCell(cell(k, money(r.get("debit")), false, Element.ALIGN_RIGHT, w[3], 0, 0, 0, 0.4f));
                t.addCell(cell(k, money(r.get("credit")), false, Element.ALIGN_RIGHT, w[4], 0, 0, 0, 0.4f));
                t.addCell(cell(k, drCr(r.get("closing")), true, Element.ALIGN_RIGHT, w[5], 0, 0, 0, 0.4f));
            }
            Map<String, Object> tot = (Map<String, Object>) rep.get("totals");
            PdfPCell lab = cell(k, bn ? "মোট" : "Total", true, Element.ALIGN_LEFT, w[0] + w[1], 0, 0.8f, 2f, 0);
            lab.setColspan(2);
            t.addCell(lab);
            t.addCell(cell(k, drCr(tot.get("opening")), true, Element.ALIGN_RIGHT, w[2], 0, 0.8f, 2f, 0));
            t.addCell(cell(k, money(tot.get("debit")), true, Element.ALIGN_RIGHT, w[3], 0, 0.8f, 2f, 0));
            t.addCell(cell(k, money(tot.get("credit")), true, Element.ALIGN_RIGHT, w[4], 0, 0.8f, 2f, 0));
            t.addCell(cell(k, drCr(tot.get("closing")), true, Element.ALIGN_RIGHT, w[5], 0, 0.8f, 2f, 0));
            x.doc.add(t);
            return x.close();
        } catch (Exception e) {
            throw new ApiException("Could not create the PDF: " + e.getMessage());
        }
    }

    /** All customers under their salesperson, with a subtotal each; one salesperson when an id is given ("none" = without one). */
    @SuppressWarnings("unchecked")
    static byte[] partiesBySalesperson(Map<String, Object> rep, String salespersonId, boolean bn) {
        try {
            boolean one = salespersonId != null && !salespersonId.isBlank();
            String want = "none".equals(salespersonId) ? "" : salespersonId;
            List<Map<String, Object>> groups = ((List<Map<String, Object>>) rep.get("groups")).stream()
                .filter(g -> !one || want.equals(g.get("salespersonId"))).toList();
            Ctx x = new Ctx(com.lowagie.text.PageSize.A4.rotate(), bn);
            PdfKit k = x.kit;
            int L = Element.ALIGN_LEFT, R = Element.ALIGN_RIGHT;
            header(x, bn ? "পার্টি স্টেটমেন্ট: সেলসপারসন অনুযায়ী গ্রাহক" : "Party statement: Customers by salesperson",
                date(rep.get("from")) + " – " + date(rep.get("to")), null);
            float[] ratio = {1.2f, 3.5f, 2.6f, 1.6f, 1.9f, 1.7f, 1.7f, 1.9f};
            float[] w = k.cols(ratio);
            PdfPTable t = new PdfPTable(ratio);
            t.setWidthPercentage(100);
            t.setHeaderRows(1);
            String[] heads = bn
                ? new String[]{"কোড", "গ্রাহক", "গ্রুপ", "মোবাইল", "প্রারম্ভিক জের", "ডেবিট", "ক্রেডিট", "সমাপনী জের"}
                : new String[]{"Code", "Customer", "Group", "Mobile", "Opening", "Debit", "Credit", "Closing"};
            for (int i = 0; i < 8; i++) t.addCell(head(k, heads[i], i < 4 ? L : R, w[i]));
            float all = 0;
            for (float f : w) all += f;
            for (Map<String, Object> g : groups) {
                List<Map<String, Object>> rows = (List<Map<String, Object>>) g.get("rows");
                String sp = g.get("name") == null ? (bn ? "সেলসপারসন নেই" : "No salesperson") : pick(bn, g.get("name"), g.get("nameBn"));
                PdfPCell h = cell(k, sp + " (" + (bn ? bnDigits(String.valueOf(rows.size())) : rows.size()) + ")", true, L, all, 0, 0, 0.8f, 0);
                h.setColspan(8); h.setPaddingTop(8);
                t.addCell(h);
                for (Map<String, Object> r : rows) {
                    t.addCell(cell(k, String.valueOf(r.get("code")), false, L, w[0], 0, 0, 0, 0.4f));
                    t.addCell(cell(k, pick(bn, r.get("name"), r.get("nameBn")), false, L, w[1], 0, 0, 0, 0.4f));
                    t.addCell(cell(k, r.get("under") == null ? "" : pick(bn, r.get("under"), r.get("underBn")), false, L, w[2], 0, 0, 0, 0.4f));
                    t.addCell(cell(k, r.get("mobile") == null ? "" : r.get("mobile").toString(), false, L, w[3], 0, 0, 0, 0.4f));
                    t.addCell(cell(k, drCr(r.get("opening")), false, R, w[4], 0, 0, 0, 0.4f));
                    t.addCell(cell(k, money(r.get("debit")), false, R, w[5], 0, 0, 0, 0.4f));
                    t.addCell(cell(k, money(r.get("credit")), false, R, w[6], 0, 0, 0, 0.4f));
                    t.addCell(cell(k, drCr(r.get("closing")), true, R, w[7], 0, 0, 0, 0.4f));
                }
                partyTotal(t, k, w, (bn ? "উপমোট: " : "Subtotal: ") + sp, g, 0.8f, 0.8f);
            }
            if (!one) partyTotal(t, k, w, bn ? "সর্বমোট" : "Grand total", (Map<String, Object>) rep.get("totals"), 0.8f, 2f);
            x.doc.add(t);
            return x.close();
        } catch (Exception e) {
            throw new ApiException("Could not create the PDF: " + e.getMessage());
        }
    }

    private static void partyTotal(PdfPTable t, PdfKit k, float[] w, String label, Map<String, Object> m, float top, float bottom) {
        PdfPCell lab = cell(k, label, true, Element.ALIGN_LEFT, w[0] + w[1] + w[2] + w[3], 0, top, bottom, 0);
        lab.setColspan(4);
        t.addCell(lab);
        t.addCell(cell(k, drCr(m.get("opening")), true, Element.ALIGN_RIGHT, w[4], 0, top, bottom, 0));
        t.addCell(cell(k, money(m.get("debit")), true, Element.ALIGN_RIGHT, w[5], 0, top, bottom, 0));
        t.addCell(cell(k, money(m.get("credit")), true, Element.ALIGN_RIGHT, w[6], 0, top, bottom, 0));
        t.addCell(cell(k, drCr(m.get("closing")), true, Element.ALIGN_RIGHT, w[7], 0, top, bottom, 0));
    }

    // ------------------------------------------------------------------ daily due and collection
    private static final Color YELLOW = new Color(255, 255, 0);
    private static final String[] DUE_COLS = {"opening", "newDue", "collection", "moreDue", "moreCollection", "closing", "sales"};

    private static String bnDigits(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) b.append(c >= '0' && c <= '9' ? (char) (c - '0' + '\u09E6') : c);
        return b.toString();
    }

    /** Like the office's own sheet: 1,234,567.00, and a dash for an empty "more due" / "more collected". */
    private static String plain(Object o, boolean dash) {
        BigDecimal v = new BigDecimal(o.toString());
        return v.signum() == 0 && dash ? "-" : String.format(Locale.ENGLISH, "%,.2f", v);
    }

    private static PdfPCell box(PdfKit k, String text, boolean bold, int align, float w, boolean yellow) {
        PdfPCell c = k.cell(text, bold, 8.5f, Color.BLACK, align, w, 3.5f);
        c.setBorder(Rectangle.BOX); c.setBorderWidth(0.7f); c.setBorderColor(Color.BLACK);
        if (!com.mim.erp.common.BanglaPdf.hasBengali(text)) { c.setPaddingTop(2); c.setPaddingBottom(5.5f); }   // level with the Bangla names
        if (yellow) c.setBackgroundColor(YELLOW);
        return c;
    }

    @SuppressWarnings("unchecked")
    static byte[] dailyDue(Map<String, Object> rep, boolean bn) {
        try {
            Ctx x = new Ctx(com.lowagie.text.PageSize.A4, bn, 20);
            PdfKit k = x.kit;
            String day = LocalDate.parse(rep.get("date").toString()).format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));
            x.doc.add(k.para("MIM ENTERPRISE", true, false, 14, Color.BLACK, Element.ALIGN_CENTER, 0, 3));
            x.doc.add(k.para(bn ? "নতুন বাকি ও আদায়ের হিসাব - " + bnDigits(day) : "New due and collection - " + day,
                true, false, 11, Color.BLACK, Element.ALIGN_CENTER, 0, 8));
            x.doc.add(k.para(" ", false, false, 4, Color.BLACK, Element.ALIGN_CENTER, 0, 2));

            float[] ratio = {0.55f, 1.75f, 1.4f, 1.2f, 1.2f, 1.2f, 1.2f, 1.4f, 1.25f};
            float[] w = k.cols(ratio);
            PdfPTable t = new PdfPTable(ratio);
            t.setWidthPercentage(100);
            t.setHeaderRows(1);
            String[] heads = bn
                ? new String[]{"ক্রম", "নাম", "সাবেক বাকি", "নতুন বাকি", "আদায়", "বেশি বাকি", "বেশি আদায়", "সমাপনী বাকি", "বিক্রয়"}
                : new String[]{"No.", "Name", "Previous due", "New due", "Collection", "More due", "More collected", "Closing due", "Sales"};
            for (int i = 0; i < 9; i++)
                t.addCell(box(k, heads[i], true, Element.ALIGN_CENTER, w[i], i == 3 || i == 4 || i == 7));
            int no = 0;
            for (Map<String, Object> r : (List<Map<String, Object>>) rep.get("rows")) {
                boolean none = r.get("salespersonId") == null;
                String serial = String.valueOf(++no);
                t.addCell(box(k, bn ? bnDigits(serial) : serial, false, Element.ALIGN_CENTER, w[0], none));
                t.addCell(box(k, none ? (bn ? "অন্যান্য" : "Others") : pick(bn, r.get("name"), r.get("nameBn")), false, Element.ALIGN_LEFT, w[1], none));
                for (int i = 0; i < 7; i++)
                    t.addCell(box(k, plain(r.get(DUE_COLS[i]), i == 3 || i == 4), false, Element.ALIGN_RIGHT, w[i + 2], none));
            }
            Map<String, Object> tot = (Map<String, Object>) rep.get("totals");
            PdfPCell lab = box(k, bn ? "সর্বমোট:" : "Total:", true, Element.ALIGN_RIGHT, w[0] + w[1], false);
            lab.setColspan(2);
            t.addCell(lab);
            for (int i = 0; i < 7; i++) t.addCell(box(k, plain(tot.get(DUE_COLS[i]), false), true, Element.ALIGN_RIGHT, w[i + 2], true));
            PdfPCell gap = box(k, "", false, Element.ALIGN_LEFT, w[0], false);
            gap.setColspan(6); gap.setBorder(Rectangle.NO_BORDER);
            t.addCell(gap);
            PdfPCell hw = box(k, bn ? "***হার্ডওয়্যার বিক্রয়:" : "***Hardware sales:", true, Element.ALIGN_RIGHT, w[6] + w[7], true);
            hw.setColspan(2);
            t.addCell(hw);
            t.addCell(box(k, plain(rep.get("hardwareSales"), false), true, Element.ALIGN_RIGHT, w[8], true));
            x.doc.add(t);
            return x.close();
        } catch (Exception e) {
            throw new ApiException("Could not create the PDF: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ sales register
    private static final Color REG_HEAD = new Color(0xE4, 0xFB, 0xCB);
    private static final Color CREDIT_BAND = new Color(0xFD, 0xE9, 0xD0), CASH_BAND = new Color(0xD8, 0xF0, 0xDC);

    private static PdfPCell reg(PdfKit k, String text, boolean bold, int align, float w, int span, Color fill, float line) {
        PdfPCell c = k.cell(text, bold, 8, Color.BLACK, align, w, 2.6f);
        if (!com.mim.erp.common.BanglaPdf.hasBengali(text)) { c.setPaddingTop(1.5f); c.setPaddingBottom(4f); }
        c.setColspan(span);
        // black and white only: no fills, thin black rules between rows (fill is kept in the signature, unused)
        c.setBorder(Rectangle.BOTTOM); c.setBorderWidthBottom(line > 0.5f ? line : 0.25f); c.setBorderColorBottom(Color.BLACK);
        return c;
    }

    /** Bill by bill with items, like the old software's Sales Register, but credit and cash sales in their own parts. */
    @SuppressWarnings("unchecked")
    static byte[] salesRegister(Map<String, Object> rep, String mode, boolean bn) {
        try {
            Ctx x = new Ctx(com.lowagie.text.PageSize.A4, bn, 24);
            PdfKit k = x.kit;
            int L = Element.ALIGN_LEFT, R = Element.ALIGN_RIGHT;
            String from = date(rep.get("from")), to = date(rep.get("to"));
            header(x, bn ? "বিক্রয় রেজিস্টার" : "Sales Register", from.equals(to) ? from : from + (bn ? " থেকে " : " to ") + to, null);
            float[] ratio = {1.15f, 1.95f, 3.95f, 1.2f, 0.75f, 1.3f, 1.3f, 1.6f};
            float[] w = k.cols(ratio);
            PdfPTable t = new PdfPTable(ratio);
            t.setWidthPercentage(100);
            t.setHeaderRows(1);
            String[] heads = bn
                ? new String[]{"তারিখ", "বিল নং", "বিবরণ", "পরিমাণ", "একক", "দর", "যোগ / বাদ", "মোট টাকা"}
                : new String[]{"Date", "Ref. No", "Particulars", "Qty", "Unit", "Rate", "Add / Less", "Total Amount"};
            for (int i = 0; i < 8; i++) t.addCell(reg(k, heads[i], true, i < 3 || i == 4 ? L : R, w[i], 1, REG_HEAD, 1f));

            float left3 = w[0] + w[1] + w[2], mid = w[3] + w[4] + w[5];
            for (String part : List.of("credit", "cash")) {
                boolean credit = "credit".equals(part);
                if (credit ? "CASH".equalsIgnoreCase(mode) : "CREDIT".equalsIgnoreCase(mode)) continue;
                Color band = credit ? CREDIT_BAND : CASH_BAND;
                Map<String, Object> p = (Map<String, Object>) rep.get(part);
                String title = credit ? (bn ? "বাকি বিক্রয়" : "Credit sales") : (bn ? "নগদ বিক্রয়" : "Cash sales");
                String count = String.valueOf(p.get("count"));
                t.addCell(reg(k, title + " (" + (bn ? bnDigits(count) + "টি বিল" : count + ("1".equals(count) ? " bill" : " bills")) + ")", true, L, k.pageWidth(), 8, band, 0.8f));
                List<Map<String, Object>> bills = (List<Map<String, Object>>) p.get("bills");
                if (bills.isEmpty()) t.addCell(reg(k, bn ? "কোনো বিক্রয় নেই" : "No sales", false, L, k.pageWidth(), 8, null, 0.4f));
                for (Map<String, Object> b : bills) {
                    String who = pick(bn, b.get("customer"), b.get("customerBn"));
                    if ("BANK".equals(b.get("mode"))) who += bn ? " - ব্যাংক" : " - Bank";
                    t.addCell(reg(k, date(b.get("date")), false, L, w[0], 1, null, 0.4f));
                    t.addCell(reg(k, String.valueOf(b.get("refNo")), true, L, w[1], 1, null, 0.4f));
                    t.addCell(reg(k, who, true, L, k.pageWidth() - w[0] - w[1], 6, null, 0.4f));
                    for (Map<String, Object> l : (List<Map<String, Object>>) b.get("lines")) {
                        t.addCell(reg(k, "", false, L, w[0] + w[1], 2, null, 0.4f));
                        t.addCell(reg(k, pick(bn, l.get("name"), l.get("nameBn")), false, L, w[2], 1, null, 0.4f));
                        t.addCell(reg(k, plain(l.get("qty"), false), false, R, w[3], 1, null, 0.4f));
                        t.addCell(reg(k, k.qty(BigDecimal.ONE, String.valueOf(l.get("unit"))).substring(1).trim(), false, L, w[4], 1, null, 0.4f));
                        t.addCell(reg(k, plain(l.get("rate"), false), false, R, w[5], 1, null, 0.4f));
                        t.addCell(reg(k, "", false, R, w[6], 1, null, 0.4f));
                        t.addCell(reg(k, plain(l.get("amount"), false), false, R, w[7], 1, null, 0.4f));
                    }
                    BigDecimal add = (BigDecimal) b.get("transport"), less = (BigDecimal) b.get("discount");
                    boolean extra = add.signum() != 0 || less.signum() != 0;
                    regTotal(t, k, w, bn ? "উপমোট:" : "Sub Total:", b.get("qty"), b.get("subTotal"), null, extra ? 0.4f : 0.8f);
                    BigDecimal lifting = (BigDecimal) b.get("lifting");
                    if (lifting == null) {
                        if (add.signum() != 0) regExtra(t, k, w, bn ? "যোগ: পরিবহন ও উঠানো-নামানো" : "Add: Transport & Lifting", add);
                    } else {
                        BigDecimal carriage = add.subtract(lifting);
                        if (carriage.signum() != 0) regExtra(t, k, w, bn ? "যোগ: পরিবহন" : "Add: Transport", carriage);
                        if (lifting.signum() != 0) regExtra(t, k, w, bn ? "যোগ: উঠানো-নামানো" : "Add: Lifting", lifting);
                    }
                    if (less.signum() != 0) {
                        String by = b.get("discountBy") == null || b.get("discountBy").toString().isBlank() ? "" : " (" + b.get("discountBy") + ")";
                        regExtra(t, k, w, (bn ? "বাদ: ডিসকাউন্ট" : "Less: Discount") + by, less.negate());
                    }
                    if (extra) regTotal(t, k, w, bn ? "নিট মোট:" : "Net Total:", null, b.get("net"), null, 0.8f);
                }
                regSummary(t, k, w, title, p, band, bn);
            }
            if (!"CREDIT".equalsIgnoreCase(mode) && !"CASH".equalsIgnoreCase(mode))
                regSummary(t, k, w, bn ? "সর্বমোট বিক্রয়" : "All sales", (Map<String, Object>) rep.get("total"), REG_HEAD, bn);
            x.doc.add(t);
            return x.close();
        } catch (Exception e) {
            throw new ApiException("Could not create the PDF: " + e.getMessage());
        }
    }

    /** Sales ledger: one line per bill, payment type and running total. */
    @SuppressWarnings("unchecked")
    static byte[] salesLedger(Map<String, Object> rep, String mode, boolean bn) {
        try {
            Ctx x = new Ctx(com.lowagie.text.PageSize.A4, bn, 24);
            PdfKit k = x.kit;
            int L = Element.ALIGN_LEFT, R = Element.ALIGN_RIGHT;
            String from = date(rep.get("from")), to = date(rep.get("to"));
            String title = "CREDIT".equalsIgnoreCase(mode) ? (bn ? "বিক্রয় খতিয়ান - বাকি বিক্রয়" : "Sales Ledger - Credit sales")
                : "CASH".equalsIgnoreCase(mode) ? (bn ? "বিক্রয় খতিয়ান - নগদ বিক্রয়" : "Sales Ledger - Cash sales")
                : bn ? "বিক্রয় খতিয়ান" : "Sales Ledger";
            header(x, title, from.equals(to) ? from : from + (bn ? " থেকে " : " to ") + to, null);
            float[] ratio = {1.2f, 1.5f, 3.6f, 2.3f, 1f, 1.7f, 1.8f};
            float[] w = k.cols(ratio);
            PdfPTable t = new PdfPTable(ratio);
            t.setWidthPercentage(100);
            t.setHeaderRows(1);
            String[] heads = bn
                ? new String[]{"তারিখ", "বিল নং", "গ্রাহক", "বিক্রয়কর্মী", "পরিশোধ", "টাকা", "ক্রমযোগ"}
                : new String[]{"Date", "Bill No", "Customer", "Salesperson", "Payment", "Amount", "Running Total"};
            for (int i = 0; i < 7; i++) t.addCell(reg(k, heads[i], true, i < 5 ? L : R, w[i], 1, REG_HEAD, 1f));
            Map<String, String> names = bn ? Map.of("CASH", "নগদ", "BANK", "ব্যাংক", "CREDIT", "বাকি") : Map.of("CASH", "Cash", "BANK", "Bank", "CREDIT", "Credit");
            List<Map<String, Object>> rows = (List<Map<String, Object>>) rep.get("rows");
            if (rows.isEmpty()) t.addCell(reg(k, bn ? "কোনো বিক্রয় নেই" : "No sales", false, L, k.pageWidth(), 7, null, 0.4f));
            for (Map<String, Object> r : rows) {
                t.addCell(reg(k, date(r.get("date")), false, L, w[0], 1, null, 0.4f));
                t.addCell(reg(k, String.valueOf(r.get("refNo")), false, L, w[1], 1, null, 0.4f));
                t.addCell(reg(k, pick(bn, r.get("customer"), r.get("customerBn")), false, L, w[2], 1, null, 0.4f));
                t.addCell(reg(k, r.get("salesperson") == null ? "-" : pick(bn, r.get("salesperson"), r.get("salespersonBn")), false, L, w[3], 1, null, 0.4f));
                t.addCell(reg(k, names.getOrDefault(String.valueOf(r.get("mode")), ""), false, L, w[4], 1, null, 0.4f));
                t.addCell(reg(k, plain(r.get("amount"), false), false, R, w[5], 1, null, 0.4f));
                t.addCell(reg(k, plain(r.get("running"), false), false, R, w[6], 1, null, 0.4f));
            }
            Map<String, BigDecimal> sums = (Map<String, BigDecimal>) rep.get("sums");
            float left = w[0] + w[1] + w[2] + w[3] + w[4];
            for (String m : List.of("CASH", "BANK", "CREDIT")) {
                if (sums.get(m).signum() == 0) continue;
                t.addCell(reg(k, (bn ? "মোট " : "Total ") + names.get(m), true, L, left, 5, null, 0.4f));
                t.addCell(reg(k, plain(sums.get(m), false), true, R, w[5], 1, null, 0.4f));
                t.addCell(reg(k, "", false, R, w[6], 1, null, 0.4f));
            }
            t.addCell(reg(k, bn ? "সর্বমোট বিক্রয়" : "Total sales", true, L, left, 5, null, 1.2f));
            t.addCell(reg(k, plain(rep.get("total"), false), true, R, w[5], 1, null, 1.2f));
            t.addCell(reg(k, "", false, R, w[6], 1, null, 1.2f));
            x.doc.add(t);
            return x.close();
        } catch (Exception e) {
            throw new ApiException("Could not create the PDF: " + e.getMessage());
        }
    }

    private static void regTotal(PdfPTable t, PdfKit k, float[] w, String label, Object qty, Object amount, Color fill, float line) {
        t.addCell(reg(k, label, true, Element.ALIGN_LEFT, w[0] + w[1] + w[2], 3, fill, line));
        t.addCell(reg(k, qty == null ? "" : plain(qty, false), true, Element.ALIGN_RIGHT, w[3], 1, fill, line));
        t.addCell(reg(k, "", false, Element.ALIGN_RIGHT, w[4] + w[5] + w[6], 3, fill, line));
        t.addCell(reg(k, plain(amount, false), true, Element.ALIGN_RIGHT, w[7], 1, fill, line));
    }

    private static void regExtra(PdfPTable t, PdfKit k, float[] w, String label, BigDecimal amount) {
        t.addCell(reg(k, "", false, Element.ALIGN_LEFT, w[0] + w[1], 2, null, 0.4f));
        t.addCell(reg(k, label, false, Element.ALIGN_LEFT, w[2] + w[3] + w[4] + w[5], 4, null, 0.4f));
        t.addCell(reg(k, plain(amount, false), false, Element.ALIGN_RIGHT, w[6], 1, null, 0.4f));
        t.addCell(reg(k, "", false, Element.ALIGN_RIGHT, w[7], 1, null, 0.4f));
    }

    /** Totals of one part: goods, transport added, discount taken off, net. */
    private static void regSummary(PdfPTable t, PdfKit k, float[] w, String title, Map<String, Object> p, Color fill, boolean bn) {
        BigDecimal add = (BigDecimal) p.get("transport"), less = (BigDecimal) p.get("discount");
        if (add.signum() != 0 || less.signum() != 0) {
            regTotal(t, k, w, title + (bn ? " - পণ্যের মূল্য" : " - goods"), p.get("qty"), p.get("subTotal"), fill, 0.4f);
            regTotal(t, k, w, bn ? "মোট যোগ:" : "Total Add:", null, add, fill, 0.4f);
            regTotal(t, k, w, bn ? "মোট বাদ:" : "Total Less:", null, less.negate(), fill, 0.4f);
            regTotal(t, k, w, title + (bn ? " - নিট মোট" : " - net total"), null, p.get("net"), fill, 1.2f);
        } else regTotal(t, k, w, title + (bn ? " - নিট মোট" : " - net total"), p.get("qty"), p.get("net"), fill, 1.2f);
    }

    // ------------------------------------------------------------------ receivables / payables aging (landscape)
    @SuppressWarnings("unchecked")
    static byte[] aging(Map<String, Object> rep, boolean bn) {
        try {
            boolean cust = "CUSTOMER".equals(rep.get("partyType"));
            Ctx x = new Ctx(com.lowagie.text.PageSize.A4.rotate(), bn);
            PdfKit k = x.kit;
            header(x, cust ? (bn ? "প্রাপ্য বয়সভিত্তিক বিশ্লেষণ" : "Receivables aging") : (bn ? "দেনা বয়সভিত্তিক বিশ্লেষণ" : "Payables aging"),
                (bn ? "তারিখ অনুযায়ী " : "As at ") + date(rep.get("asOf")),
                bn ? "চালান তারিখ থেকে হিসাব; পরিশোধ প্রথমে পুরনো চালান মেটায়।"
                   : "Aged from invoice date; payments clear the oldest invoices first.");
            float[] ratio = {1.2f, 4f, 1.5f, 1.5f, 1.5f, 1.5f, 1.5f, 1.7f};
            float[] w = k.cols(ratio);
            PdfPTable t = new PdfPTable(ratio);
            t.setWidthPercentage(100);
            t.setHeaderRows(1);
            String[] heads = bn
                ? new String[]{"কোড", cust ? "গ্রাহক" : "সরবরাহকারী", "০–৩০ দিন", "৩১–৬০", "৬১–৯০", "৯০+", "অগ্রিম", "বকেয়া"}
                : new String[]{"Code", cust ? "Customer" : "Supplier", "0-30 days", "31-60", "61-90", "90+", "Advance", "Outstanding"};
            for (int i = 0; i < 8; i++) t.addCell(head(k, heads[i], i < 2 ? Element.ALIGN_LEFT : Element.ALIGN_RIGHT, w[i]));
            String[] keys = {"current", "d31_60", "d61_90", "over90", "unapplied", "total"};
            List<Map<String, Object>> rows = (List<Map<String, Object>>) rep.get("rows");
            for (Map<String, Object> r : rows) {
                t.addCell(cell(k, String.valueOf(r.get("code")), false, Element.ALIGN_LEFT, w[0], 0, 0, 0, 0.4f));
                t.addCell(cell(k, pick(bn, r.get("name"), r.get("nameBn")), false, Element.ALIGN_LEFT, w[1], 0, 0, 0, 0.4f));
                for (int i = 0; i < 6; i++) t.addCell(cell(k, money(r.get(keys[i])), i == 5, Element.ALIGN_RIGHT, w[i + 2], 0, 0, 0, 0.4f));
            }
            if (rows.isEmpty()) {
                PdfPCell none = cell(k, bn ? "কিছু বকেয়া নেই।" : "Nothing outstanding.", false, Element.ALIGN_LEFT, k.pageWidth(), 0, 0, 0, 0.4f);
                none.setColspan(8);
                t.addCell(none);
            }
            Map<String, Object> tot = (Map<String, Object>) rep.get("totals");
            PdfPCell lab = cell(k, bn ? "মোট" : "Total", true, Element.ALIGN_LEFT, w[0] + w[1], 0, 0.8f, 2f, 0);
            lab.setColspan(2);
            t.addCell(lab);
            for (int i = 0; i < 6; i++) t.addCell(cell(k, money(tot.get(keys[i])), true, Element.ALIGN_RIGHT, w[i + 2], 0, 0.8f, 2f, 0));
            x.doc.add(t);
            return x.close();
        } catch (Exception e) {
            throw new ApiException("Could not create the PDF: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ bill wise details (landscape)
    @SuppressWarnings("unchecked")
    static byte[] billWise(Map<String, Object> rep, boolean bn) {
        try {
            boolean supplier = "SUPPLIER".equals(rep.get("partyType"));
            Ctx x = new Ctx(com.lowagie.text.PageSize.A4.rotate(), bn);
            PdfKit k = x.kit;
            header(x, bn ? "বিল অনুযায়ী বিস্তারিত" : "Bill wise details", (bn ? "তারিখ অনুযায়ী " : "As on ") + date(rep.get("asOf")), null);
            float[] ratio = {2f, 2f, 1.2f, 1.2f, 1.3f, 1.7f, 1.7f, 1.9f, 1.1f};
            float[] w = k.cols(ratio);
            PdfPTable t = new PdfPTable(ratio);
            t.setWidthPercentage(100);
            t.setHeaderRows(1);
            String[] heads = bn
                ? new String[]{"বিল নং", "রেফারেন্স নং", "বিলের তারিখ", "শেষ তারিখ", "পরিশোধের তারিখ", "ডেবিট", "ক্রেডিট", "ব্যালেন্স", "মেয়াদোত্তীর্ণ (দিন)"}
                : new String[]{"Bill No", "Ref No.", "Bill Date", "Due Date", "Payment Date", "Debit", "Credit", "Balance", "Over Due (Days)"};
            for (int i = 0; i < 9; i++) t.addCell(head(k, heads[i], i < 5 ? Element.ALIGN_LEFT : Element.ALIGN_RIGHT, w[i]));
            List<Map<String, Object>> groups = (List<Map<String, Object>>) rep.get("groups");
            for (Map<String, Object> g : groups) {
                String group = g.get("name") == null ? (bn ? "গ্রুপ নেই" : "No group") : pick(bn, g.get("name"), g.get("nameBn"));
                t.addCell(billWiseSpan(k, group, 0));
                for (Map<String, Object> p : BillWiseReportService.partiesOf(g)) {
                    t.addCell(billWiseSpan(k, pick(bn, p.get("name"), p.get("nameBn")), 10));
                    for (Map<String, Object> b : (List<Map<String, Object>>) p.get("bills")) {
                        List<Map<String, Object>> pays = (List<Map<String, Object>>) b.get("payments");
                        // a bill nothing was paid on carries its balance on its own line
                        billWiseRow(t, k, w, supplier, false, new String[]{str(b.get("docNo")), str(b.get("ref")), date(b.get("date")), date(b.get("dueDate")), ""},
                            b.get("amount"), null, pays.isEmpty() ? b.get("balance") : null, String.valueOf(b.get("overdueDays")));
                        for (Map<String, Object> m : pays)
                            billWiseRow(t, k, w, supplier, false, new String[]{str(m.get("docNo")), str(m.get("ref")), "", "", date(m.get("date"))}, null, m.get("amount"), null, "");
                        if (!pays.isEmpty())
                            billWiseRow(t, k, w, supplier, true, new String[]{bn ? "বিল মোট" : "Bill total"}, b.get("amount"), b.get("paid"), b.get("balance"), "");
                    }
                    for (Map<String, Object> a : (List<Map<String, Object>>) p.get("advances"))
                        billWiseRow(t, k, w, supplier, false, new String[]{str(a.get("docNo")), bn ? "অগ্রিম" : "Advance", "", "", date(a.get("date"))},
                            null, a.get("amount"), ((BigDecimal) a.get("amount")).negate(), "");
                    if (((BigDecimal) p.get("settled")).signum() > 0)
                        billWiseRow(t, k, w, supplier, false, new String[]{bn ? "সম্পূর্ণ পরিশোধিত বিল" : "Bills paid in full"}, p.get("settled"), p.get("settled"), null, "");
                    billWiseRow(t, k, w, supplier, true, new String[]{bn ? "পার্টির মোট" : "Party total"}, p.get("billed"), p.get("paid"), p.get("balance"), "");
                }
                if (BillWiseReportService.partiesOf(g).size() > 1)
                    billWiseRow(t, k, w, supplier, true, new String[]{(bn ? "গ্রুপের মোট: " : "Group total: ") + group}, g.get("billed"), g.get("paid"), g.get("balance"), "");
            }
            if (groups.isEmpty()) t.addCell(billWiseSpan(k, bn ? "কোনো বকেয়া নেই।" : "Nothing outstanding.", 0));
            else billWiseRow(t, k, w, supplier, true, new String[]{bn ? "সর্বমোট" : "Grand total"}, rep.get("billed"), rep.get("paid"), rep.get("balance"), "");
            x.doc.add(t);
            return x.close();
        } catch (Exception e) {
            throw new ApiException("Could not create the PDF: " + e.getMessage());
        }
    }

    private static String str(Object o) { return o == null ? "" : o.toString(); }

    private static PdfPCell billWiseSpan(PdfKit k, String text, float indent) {
        PdfPCell c = cell(k, text, true, Element.ALIGN_LEFT, k.pageWidth(), indent, 0, 0, 0.4f);
        c.setColspan(9);
        return c;
    }

    /** One line; text holds the five left columns, or a single label across them. Bills are credit for a supplier, debit for a customer. */
    private static void billWiseRow(PdfPTable t, PdfKit k, float[] w, boolean supplier, boolean bold, String[] text,
                                    Object billed, Object paid, Object balance, String days) {
        float top = bold ? 0.6f : 0;
        if (text.length == 1) {
            PdfPCell c = cell(k, text[0], bold, Element.ALIGN_LEFT, w[0] + w[1] + w[2] + w[3] + w[4], 20, top, 0, 0.4f);
            c.setColspan(5);
            t.addCell(c);
        } else for (int i = 0; i < 5; i++) t.addCell(cell(k, text[i], false, Element.ALIGN_LEFT, w[i], i == 0 ? 20 : 0, top, 0, 0.4f));
        String bal = "";
        if (balance != null) {
            BigDecimal b = (BigDecimal) balance;
            bal = b.signum() == 0 ? "-" : money(b.abs()) + ((b.signum() > 0) == supplier ? " Cr" : " Dr");
        }
        t.addCell(cell(k, money(supplier ? paid : billed), bold, Element.ALIGN_RIGHT, w[5], 0, top, 0, 0.4f));
        t.addCell(cell(k, money(supplier ? billed : paid), bold, Element.ALIGN_RIGHT, w[6], 0, top, 0, 0.4f));
        t.addCell(cell(k, bal, bold, Element.ALIGN_RIGHT, w[7], 0, top, 0, 0.4f));
        t.addCell(cell(k, days, bold, Element.ALIGN_RIGHT, w[8], 0, top, 0, 0.4f));
    }

    // ------------------------------------------------------------------ VAT and AIT summary
    static byte[] tax(Map<String, Object> s, boolean bn) {
        try {
            Ctx x = new Ctx(com.lowagie.text.PageSize.A4, bn);
            PdfKit k = x.kit;
            header(x, bn ? "ভ্যাট ও এআইটি সারসংক্ষেপ" : "VAT and AIT summary",
                date(s.get("from")) + " – " + date(s.get("to")), null);
            float[] ratio = {6f, 2f};
            float[] w = k.cols(ratio);
            PdfPTable t = new PdfPTable(ratio);
            t.setWidthPercentage(100);
            t.addCell(head(k, bn ? "বিবরণ" : "Particulars", Element.ALIGN_LEFT, w[0]));
            t.addCell(head(k, bn ? "পরিমাণ" : "Amount", Element.ALIGN_RIGHT, w[1]));
            String[][] lines = {
                {"outputVat", "Output VAT collected (ledger 2100)", "আদায়কৃত আউটপুট ভ্যাট (খতিয়ান ২১০০)", "0"},
                {"inputVat", "Less: input VAT paid on purchases (ledger 1450)", "বাদ: ক্রয়ে প্রদত্ত ইনপুট ভ্যাট (খতিয়ান ১৪৫০)", "0"},
                {"vdsCredit", "Less: VAT deducted at source by customers (ledger 1470)", "বাদ: গ্রাহক কর্তৃক উৎসে কর্তিত ভ্যাট (খতিয়ান ১৪৭০)", "0"},
                {"netVatPayable", "Net VAT payable / (refundable)", "নিট প্রদেয় / (ফেরতযোগ্য) ভ্যাট", "1"},
                {"aitWithheld", "AIT / TDS withheld from payees, payable to NBR (ledger 2120)", "প্রাপকের কাছ থেকে কর্তিত এআইটি/টিডিএস, এনবিআরকে প্রদেয় (খতিয়ান ২১২০)", "0"},
                {"vdsWithheld", "VAT deducted at source from suppliers, payable to NBR (ledger 2110)", "সরবরাহকারীর কাছ থেকে উৎসে কর্তিত ভ্যাট, এনবিআরকে প্রদেয় (খতিয়ান ২১১০)", "0"},
                {"aitPaid", "Advance income tax suffered on our sales (ledger 1460)", "বিক্রয়ে অগ্রিম আয়কর (খতিয়ান ১৪৬০)", "0"}};
            for (String[] l : lines) {
                boolean strong = "1".equals(l[3]);
                t.addCell(cell(k, bn ? l[2] : l[1], strong, Element.ALIGN_LEFT, w[0], 0, strong ? 0.8f : 0, strong ? 1.5f : 0, strong ? 0 : 0.4f));
                t.addCell(cell(k, money(s.get(l[0])), strong, Element.ALIGN_RIGHT, w[1], 0, strong ? 0.8f : 0, strong ? 1.5f : 0, strong ? 0 : 0.4f));
            }
            x.doc.add(t);
            x.doc.add(k.para(bn
                ? "এই অঙ্কগুলো ভ্যাট ও এআইটি খতিয়ানের পোস্টিং থেকে এসেছে। জার্নাল এন্ট্রির মাধ্যমে এই খতিয়ানে ভ্যাট ও এআইটি লিপিবদ্ধ করুন।"
                : "These figures come from postings to the VAT and AIT ledgers. Record VAT and AIT with a journal entry against these ledgers.",
                false, true, 8, Color.GRAY, Element.ALIGN_LEFT, 12, 0));
            return x.close();
        } catch (Exception e) {
            throw new ApiException("Could not create the PDF: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ accounting control checks
    @SuppressWarnings("unchecked")
    static byte[] checks(Map<String, Object> rep, boolean bn) {
        try {
            Ctx x = new Ctx(com.lowagie.text.PageSize.A4, bn);
            PdfKit k = x.kit;
            boolean ok = Boolean.TRUE.equals(rep.get("ok"));
            header(x, bn ? "হিসাব নিয়ন্ত্রণ যাচাই" : "Accounting control checks",
                (bn ? "তারিখ অনুযায়ী " : "As at ") + date(rep.get("asOf")),
                ok ? (bn ? "সব অখণ্ডতা যাচাই সফল।" : "All integrity checks passed.")
                   : (bn ? "কিছু যাচাই ব্যর্থ - FAIL চিহ্নিত আইটেম দেখুন।" : "Some checks failed - review the items marked FAIL."));
            float[] ratio = {1f, 8f};
            float[] w = k.cols(ratio);
            PdfPTable t = new PdfPTable(ratio);
            t.setWidthPercentage(100);
            t.addCell(head(k, bn ? "অবস্থা" : "Status", Element.ALIGN_LEFT, w[0]));
            t.addCell(head(k, bn ? "যাচাই" : "Check", Element.ALIGN_LEFT, w[1]));
            for (Map<String, Object> c : (List<Map<String, Object>>) rep.get("checks")) {
                String status = String.valueOf(c.get("status"));
                t.addCell(cell(k, status, true, Element.ALIGN_LEFT, w[0], 0, 0, 0, 0.4f));
                StringBuilder sb = new StringBuilder(String.valueOf(c.get("title"))).append('\n').append(c.get("detail"));
                Map<String, Object> fig = (Map<String, Object>) c.get("figures");
                if (fig != null && !fig.isEmpty()) {
                    sb.append('\n');
                    fig.forEach((key, v) -> sb.append(key).append(": ")
                        .append(v instanceof Number ? MONEY.format(new BigDecimal(v.toString())) : v).append("   "));
                }
                t.addCell(cell(k, sb.toString().trim(), false, Element.ALIGN_LEFT, w[1], 0, 0, 0, 0.4f));
            }
            x.doc.add(t);
            return x.close();
        } catch (Exception e) {
            throw new ApiException("Could not create the PDF: " + e.getMessage());
        }
    }

    private static String titleBn(String en) {
        return switch (en) {
            case "Statement of financial position" -> "আর্থিক অবস্থার বিবরণী";
            case "Statement of profit or loss" -> "মুনাফা বা ক্ষতির বিবরণী";
            case "Statement of changes in equity" -> "মালিকানা স্বত্বের পরিবর্তনের বিবরণী";
            case "Statement of cash flows" -> "নগদ প্রবাহ বিবরণী";
            default -> en;
        };
    }
}
