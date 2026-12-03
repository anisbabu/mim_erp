package com.mim.erp.accounting;

import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import com.mim.erp.common.ApiException;
import com.mim.erp.common.PdfKit;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Branded "Money Receipt" slip handed to a customer when cash/cheque is received from them. */
public final class MoneyReceiptPdf {

    private MoneyReceiptPdf() {}

    // 8.5 x 4.67 in landscape slip — taller than the plain 4 in would need in English, because
    // Bengali line height (via BanglaPdf's Java2D-shaped glyph images) runs noticeably taller than
    // Latin at the same point size, and without the headroom the signature line overflows to a
    // second page in Bangla even though everything fits on one page in English.
    private static final float PAGE_W = 612f, PAGE_H = 336f;
    private static final float OUTER_INSET = 6f, INNER_INSET = 13f;
    private static final float MARGIN = INNER_INSET + 10f;
    private static final Color GREEN = new Color(0x1E, 0x7A, 0x34);
    private static final Color RED = new Color(0xC6, 0x1E, 0x1E);

    private static String money(Object o) {
        BigDecimal b = o == null ? BigDecimal.ZERO : o instanceof BigDecimal d ? d : new BigDecimal(o.toString());
        return String.format("%,.2f", b.setScale(2, RoundingMode.HALF_UP));
    }

    private static LocalDate day(Object o) {
        return o instanceof java.sql.Date d ? d.toLocalDate() : o instanceof LocalDate l ? l : null;
    }

    private static String blank(Object o) {
        String s = o == null ? "" : o.toString();
        return s.isBlank() ? "" : s;
    }

    /** "RV-2026-000123" -> "RV#000123" for display only; the stored voucher_no is never changed. */
    private static String shortNo(String voucherNo) {
        if (voucherNo == null) return "";
        int first = voucherNo.indexOf('-');
        int last = voucherNo.lastIndexOf('-');
        if (first < 0 || last < 0 || first == last) return voucherNo;
        return voucherNo.substring(0, first) + "#" + voucherNo.substring(last + 1);
    }

    static byte[] render(Map<String, Object> v, List<Map<String, Object>> allocs, BigDecimal balance, boolean bn) {
        try {
            Document doc = new Document(new Rectangle(PAGE_W, PAGE_H), MARGIN, MARGIN, MARGIN, MARGIN);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfWriter writer = PdfWriter.getInstance(doc, out);
            PdfKit.printActualSize(writer);
            doc.open();
            PdfKit kit = new PdfKit(bn, doc, writer);

            // double border: green outer, red inner
            PdfContentByte canvas = writer.getDirectContentUnder();
            canvas.setColorStroke(GREEN);
            canvas.setLineWidth(2.2f);
            canvas.rectangle(OUTER_INSET, OUTER_INSET, PAGE_W - 2 * OUTER_INSET, PAGE_H - 2 * OUTER_INSET);
            canvas.stroke();
            canvas.setColorStroke(RED);
            canvas.setLineWidth(1.2f);
            canvas.rectangle(INNER_INSET, INNER_INSET, PAGE_W - 2 * INNER_INSET, PAGE_H - 2 * INNER_INSET);
            canvas.stroke();

            String amountWord = bn ? ChequeReceiptPdf.banglaWords((BigDecimal) v.get("amount"))
                : "Taka " + ChequeReceiptPdf.words((BigDecimal) v.get("amount")) + " only";
            String voucherNo = (String) v.get("voucher_no");
            String shortVoucherNo = shortNo(voucherNo);
            String partyName = kit.name((String) v.get("party_name_bn"), (String) v.get("party_name"))
                + " (" + v.get("party_code") + ")";
            boolean bank = "BANK".equals(v.get("method"));

            // ---- header: logo floats top-left (absolute), company text centered on the full page ----
            try (InputStream is = MoneyReceiptPdf.class.getResourceAsStream("/pdf/me-logo.jpg")) {
                if (is != null) {
                    Image logo = Image.getInstance(is.readAllBytes());
                    logo.scaleToFit(54f, 54f);
                    logo.setAbsolutePosition(MARGIN, PAGE_H - MARGIN - 58f);
                    doc.add(logo);
                }
            }
            doc.add(line(kit, "MIM ENTERPRISE", true, false, 19, Color.BLACK, Element.ALIGN_CENTER, 0, 1));
            doc.add(line(kit, "1 No. City Corporation Market. Kawran Bazar, Tejgoan, Dhaka-1215.",
                false, false, 8.5f, Color.DARK_GRAY, Element.ALIGN_CENTER, 0, 0));
            String spName = blank(v.get("salesperson_name"));
            String spMobile = blank(v.get("salesperson_mobile"));
            String spValue = spName.isEmpty() ? "" : spName + (spMobile.isEmpty() ? "" : " (" + spMobile + ")");
            doc.add(line(kit, kit.l("Salesperson") + " : " + spValue, false, false, 8.5f, Color.DARK_GRAY, Element.ALIGN_CENTER, 0, 2));
            doc.add(line(kit, kit.l("Money Receipt"), true, true, 14, Color.BLACK, Element.ALIGN_CENTER, 0, 0));

            // ---- MR No / watermark / MR Date ----
            float[] mrW = kit.cols(1.3f, 1.6f, 1.3f);
            PdfPTable mrRow = new PdfPTable(new float[]{1.3f, 1.6f, 1.3f});
            mrRow.setWidthPercentage(100);
            mrRow.setSpacingBefore(4f);
            PdfPCell mrNoCell = kit.cell(kit.l("MR No.") + " : " + shortVoucherNo, true, false, 9.5f, Color.BLACK, Element.ALIGN_LEFT, mrW[0], 2f);
            mrNoCell.setBorder(Rectangle.NO_BORDER);
            PdfPCell wmCell = kit.cell("MIM ENTERPRISE", false, true, 8f, Color.LIGHT_GRAY, Element.ALIGN_CENTER, mrW[1], 2f);
            wmCell.setBorder(Rectangle.NO_BORDER);
            String displayDate = PdfKit.date(day(v.get("payment_date"))).replace('/', '-');
            PdfPCell mrDateCell = kit.cell(kit.l("MR Date") + " : " + displayDate,
                true, false, 9.5f, Color.BLACK, Element.ALIGN_RIGHT, mrW[2], 2f);
            mrDateCell.setBorder(Rectangle.NO_BORDER);
            mrRow.addCell(mrNoCell); mrRow.addCell(wmCell); mrRow.addCell(mrDateCell);
            doc.add(mrRow);

            PdfPTable ruleT = new PdfPTable(1);
            ruleT.setWidthPercentage(100);
            PdfPCell ruleCell = new PdfPCell();
            ruleCell.setFixedHeight(2f);
            ruleCell.setBorder(Rectangle.BOTTOM);
            ruleCell.setBorderWidth(1.2f);
            ruleCell.setBorderColor(RED);
            ruleT.addCell(ruleCell);
            doc.add(ruleT);

            // ---- received-from line ----
            float[] fromW = kit.cols(1.6f, 5f);
            PdfPTable from = new PdfPTable(new float[]{1.6f, 5f});
            from.setWidthPercentage(100);
            from.setSpacingBefore(6f);
            PdfPCell fl = kit.cell(kit.l("Received with thanks from"), true, false, 9.5f, Color.BLACK, Element.ALIGN_LEFT, fromW[0], 3f);
            fl.setBorder(Rectangle.NO_BORDER);
            PdfPCell fv = kit.cell(partyName, false, true, 10f, Color.BLACK, Element.ALIGN_LEFT, fromW[1], 3f);
            fv.setBorder(Rectangle.BOTTOM); fv.setBorderColor(Color.GRAY);
            from.addCell(fl); from.addCell(fv);
            doc.add(from);

            // ---- Taka amount (boxed) + amount in words ----
            float[] takaW = kit.cols(2.2f, 4.4f);
            PdfPTable taka = new PdfPTable(new float[]{2.2f, 4.4f});
            taka.setWidthPercentage(100);
            taka.setSpacingBefore(5f);
            PdfPCell amtCell = kit.cell(kit.l("Taka") + " = " + money(v.get("amount")), true, false, 11f, Color.BLACK, Element.ALIGN_CENTER, takaW[0], 4f);
            amtCell.setBackgroundColor(PdfKit.TINT);
            amtCell.setBorderColor(Color.GRAY);
            PdfPCell wordsCell = kit.cell(kit.l("Taka (In Word)") + " : " + amountWord, false, false, 9.5f, Color.BLACK, Element.ALIGN_LEFT, takaW[1], 4f);
            wordsCell.setBorder(Rectangle.BOTTOM); wordsCell.setBorderColor(Color.GRAY);
            taka.addCell(amtCell); taka.addCell(wordsCell);
            doc.add(taka);

            // a real cheque receipt (ChequeService.post) books the Payment with no reference/bank_branch of
            // its own — the actual cheque no./bank/branch live on the linked `cheque` row instead. A plain
            // bank-transfer receipt (PaymentsView's Method=Bank, no dedicated cheque no. field at all) has
            // no cheque row and no cheque number anywhere — it's labelled "Bank Transfer", not "Cheque",
            // and the Cheque no. line is dropped entirely rather than shown blank next to the bank/branch.
            String chequeNo = blank(v.get("cheque_no"));
            boolean hasCheque = !chequeNo.isEmpty();
            String chequeBank = blank(v.get("cheque_bank")), chequeBranch = blank(v.get("cheque_branch"));
            String drawnOn = !chequeBank.isEmpty() || !chequeBranch.isEmpty()
                ? (chequeBank + (!chequeBank.isEmpty() && !chequeBranch.isEmpty() ? ", " : "") + chequeBranch)
                : blank(v.get("bank_branch"));

            // ---- method / bill no ----
            float[] methodW = kit.cols(3f, 3.6f);
            PdfPTable methodRow = new PdfPTable(new float[]{3f, 3.6f});
            methodRow.setWidthPercentage(100);
            methodRow.setSpacingBefore(5f);
            String methodLabel = hasCheque ? kit.l("Cheque") : bank ? kit.l("Bank Transfer") : kit.l("Cash");
            PdfPCell mc = kit.cell(kit.l("by Cash/Cheque") + " : " + methodLabel, false, false, 9.5f, Color.BLACK, Element.ALIGN_LEFT, methodW[0], 3f);
            mc.setBorder(Rectangle.NO_BORDER);
            PdfPCell bc = kit.cell(kit.l("Bill no.") + " : " + shortVoucherNo, false, false, 9.5f, Color.BLACK, Element.ALIGN_LEFT, methodW[1], 3f);
            bc.setBorder(Rectangle.NO_BORDER);
            methodRow.addCell(mc); methodRow.addCell(bc);
            doc.add(methodRow);

            // ---- dated / cheque no (only when there's an actual cheque) / drawn on ----
            PdfPTable dRow;
            if (hasCheque) {
                float[] dW = kit.cols(2.2f, 2.4f, 2f);
                dRow = new PdfPTable(new float[]{2.2f, 2.4f, 2f});
                dRow.setWidthPercentage(100);
                dRow.setSpacingBefore(3f);
                PdfPCell d1 = kit.cell(kit.l("Dated") + " : " + displayDate, false, false, 9.5f, Color.BLACK, Element.ALIGN_LEFT, dW[0], 3f);
                d1.setBorder(Rectangle.NO_BORDER);
                PdfPCell d2 = kit.cell(kit.l("Cheque no.") + " : " + chequeNo, false, false, 9.5f, Color.BLACK, Element.ALIGN_LEFT, dW[1], 3f);
                d2.setBorder(Rectangle.NO_BORDER);
                PdfPCell d3 = kit.cell(kit.l("Drawn On") + " : " + drawnOn, false, false, 9.5f, Color.BLACK, Element.ALIGN_LEFT, dW[2], 3f);
                d3.setBorder(Rectangle.NO_BORDER);
                dRow.addCell(d1); dRow.addCell(d2); dRow.addCell(d3);
            } else {
                float[] dW = kit.cols(2.2f, 4.4f);
                dRow = new PdfPTable(new float[]{2.2f, 4.4f});
                dRow.setWidthPercentage(100);
                dRow.setSpacingBefore(3f);
                PdfPCell d1 = kit.cell(kit.l("Dated") + " : " + displayDate, false, false, 9.5f, Color.BLACK, Element.ALIGN_LEFT, dW[0], 3f);
                d1.setBorder(Rectangle.NO_BORDER);
                PdfPCell d3 = kit.cell(kit.l("Drawn On") + " : " + (bank ? drawnOn : ""), false, false, 9.5f, Color.BLACK, Element.ALIGN_LEFT, dW[1], 3f);
                d3.setBorder(Rectangle.NO_BORDER);
                dRow.addCell(d1); dRow.addCell(d3);
            }
            doc.add(dRow);

            // ---- narration ----
            doc.add(kit.para(kit.l("Narration") + " : " + blank(v.get("note")), false, false, 9.5f, Color.BLACK, Element.ALIGN_LEFT, 6, 0));

            // ---- signature ----
            float[] signW = kit.cols(3f, 2f);
            PdfPTable sign = new PdfPTable(new float[]{3f, 2f});
            sign.setWidthPercentage(100);
            sign.setSpacingBefore(16f);
            PdfPCell blankCell = new PdfPCell();
            blankCell.setBorder(Rectangle.NO_BORDER);
            PdfPCell sigCell = kit.cell(kit.l("Authorized Signature"), false, false, 9f, Color.BLACK, Element.ALIGN_CENTER, signW[1], 3f);
            sigCell.setBorder(Rectangle.TOP);
            sigCell.setBorderColor(Color.BLACK);
            sign.addCell(blankCell);
            sign.addCell(sigCell);
            doc.add(sign);

            doc.close();
            return out.toByteArray();
        } catch (DocumentException | java.io.IOException e) {
            throw new ApiException("Failed to generate money receipt");
        }
    }

    private static Element line(PdfKit kit, String text, boolean bold, boolean italic, float size, Color color, int align, float before, float after) {
        return kit.para(text, bold, italic, size, color, align, before, after);
    }
}
