package com.mim.erp.accounting;

import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import com.mim.erp.common.ApiException;
import com.mim.erp.common.BanglaPdf;
import com.mim.erp.common.PdfKit;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

/** Branded slip, same layout both ways: "Money Receipt" when cash/cheque is received from a customer,
 *  "Payment Voucher" when cash/cheque is paid out to a supplier. */
public final class MoneyReceiptPdf {

    private MoneyReceiptPdf() {}

    // 7.3 x 4.3 in landscape slip.
    private static final float PAGE_W = 7.3f * 72f, PAGE_H = 4.3f * 72f;
    // kept clear of most printers' ~4-5mm hardware dead zone, so nothing is clipped on plain-sheet printing
    private static final float OUTER_INSET = 12f;
    private static final float MARGIN = 16f, MARGIN_TOP = 20f, MARGIN_BOTTOM = 3f;
    private static final Color GREEN = new Color(0x1E, 0x7A, 0x34);
    private static final Color BLUE = new Color(0x1D, 0x4F, 0x91);
    // "Anis style" card design palette
    private static final Color A_NAVY = new Color(0x13, 0x1F, 0x3D);
    private static final Color A_GOLD = new Color(0xC9, 0xA2, 0x27);
    private static final Color A_GREEN_TXT = new Color(0x15, 0x9A, 0x5D);
    private static final Color A_GREEN_BG = new Color(0xE3, 0xF9, 0xEC);
    private static final Color A_GREEN_BORDER = new Color(0xBD, 0xEC, 0xD3);
    private static final Color A_GRAY_TXT = new Color(0x6B, 0x72, 0x80);
    private static final Color A_BORDER = new Color(0xE5, 0xE7, 0xEB);
    private static final Color A_PAGE_BG = new Color(0xF2, 0xF3, 0xF8);

    private static String money(Object o) {
        BigDecimal b = o == null ? BigDecimal.ZERO : o instanceof BigDecimal d ? d : new BigDecimal(o.toString());
        return String.format("%,.2f", b.setScale(2, RoundingMode.HALF_UP));
    }

    private static LocalDate day(Object o) {
        return o instanceof java.sql.Date d ? d.toLocalDate() : o instanceof LocalDate l ? l : null;
    }

    private static final String[] ONES = {"", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine",
        "Ten", "Eleven", "Twelve", "Thirteen", "Fourteen", "Fifteen", "Sixteen", "Seventeen", "Eighteen", "Nineteen"};
    private static final String[] TENS = {"", "", "Twenty", "Thirty", "Forty", "Fifty", "Sixty", "Seventy", "Eighty", "Ninety"};

    private static String threeDigitWords(int n) {
        StringBuilder sb = new StringBuilder();
        if (n >= 100) { sb.append(ONES[n / 100]).append(" Hundred"); n %= 100; if (n > 0) sb.append(" "); }
        if (n >= 20) { sb.append(TENS[n / 10]); if (n % 10 > 0) sb.append(" ").append(ONES[n % 10]); }
        else if (n > 0) sb.append(ONES[n]);
        return sb.toString();
    }

    /** 19600.00 -> "Nineteen Thousand Six Hundred Taka Only" (paisa added only when non-zero). */
    private static String amountInWords(BigDecimal amount) {
        BigDecimal abs = amount.abs().setScale(2, RoundingMode.HALF_UP);
        long taka = abs.longValue();
        int paisa = abs.subtract(BigDecimal.valueOf(taka)).movePointRight(2).intValue();
        long n = taka;
        long billions = n / 1_000_000_000; n %= 1_000_000_000;
        long millions = n / 1_000_000; n %= 1_000_000;
        long thousands = n / 1000; n %= 1000;
        StringBuilder sb = new StringBuilder();
        if (billions > 0) sb.append(threeDigitWords((int) billions)).append(" Billion ");
        if (millions > 0) sb.append(threeDigitWords((int) millions)).append(" Million ");
        if (thousands > 0) sb.append(threeDigitWords((int) thousands)).append(" Thousand ");
        if (n > 0) sb.append(threeDigitWords((int) n));
        String words = sb.toString().trim();
        if (words.isEmpty()) words = "Zero";
        words += " Taka";
        if (paisa > 0) words += " And " + threeDigitWords(paisa) + " Paisa";
        return words + " Only";
    }

    /** Natural text width at this size/weight, Bangla or Latin, for tight-fit column sizing. */
    private static float textW(String text, boolean bold, float size) {
        if (text == null || text.isEmpty()) return 0f;
        if (BanglaPdf.hasBengali(text)) return BanglaPdf.width(text, bold, size);
        return FontFactory.getFont(bold ? FontFactory.HELVETICA_BOLD : FontFactory.HELVETICA, size)
            .getBaseFont().getWidthPoint(text, size);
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
        return render(v, allocs, balance, bn, false);
    }

    /** {@code anis}: the card-style "Anis" design (navy/gold, status pills, account-summary and
     *  settled-bills cards) instead of the classic green cheque-style slip. Same underlying data either way. */
    static byte[] render(Map<String, Object> v, List<Map<String, Object>> allocs, BigDecimal balance, boolean bn, boolean anis) {
        if (anis) return renderAnis(v, allocs, balance, bn);
        try {
            Document doc = new Document(new Rectangle(PAGE_W, PAGE_H), MARGIN, MARGIN, MARGIN_TOP, MARGIN_BOTTOM);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfWriter writer = PdfWriter.getInstance(doc, out);
            PdfKit.printActualSize(writer);
            doc.open();
            PdfKit kit = new PdfKit(bn, doc, writer);

            // cheque-style double-ruled border: a bold outer frame plus a thin inner line a few points
            // in, the classic bank-cheque edge look instead of one plain rectangle.
            PdfContentByte canvas = writer.getDirectContentUnder();
            canvas.setColorStroke(GREEN);
            canvas.setLineWidth(2.2f);
            canvas.rectangle(OUTER_INSET, OUTER_INSET, PAGE_W - 2 * OUTER_INSET, PAGE_H - 2 * OUTER_INSET);
            canvas.stroke();
            float innerGap = 3f;
            canvas.setLineWidth(0.6f);
            canvas.rectangle(OUTER_INSET + innerGap, OUTER_INSET + innerGap,
                PAGE_W - 2 * (OUTER_INSET + innerGap), PAGE_H - 2 * (OUTER_INSET + innerGap));
            canvas.stroke();

            boolean isReceipt = "IN".equals(v.get("direction"));
            String voucherNo = (String) v.get("voucher_no");
            String shortVoucherNo = shortNo(voucherNo);
            String partyName = kit.name((String) v.get("party_name_bn"), (String) v.get("party_name"))
                + " (" + v.get("party_code") + ")";
            boolean bank = "BANK".equals(v.get("method"));

            // ---- header: logo floats top-left (absolute), clipped to a circle, company text centered
            // on the full page ----
            try (InputStream is = MoneyReceiptPdf.class.getResourceAsStream("/pdf/me-logo.jpg")) {
                if (is != null) {
                    Image logo = Image.getInstance(is.readAllBytes());
                    float d = 46f;
                    logo.scaleToFit(d, d);
                    float lx = MARGIN, ly = PAGE_H - MARGIN_TOP - 50f;
                    float cx = lx + d / 2f, cy = ly + d / 2f, r = d / 2f;
                    logo.setAbsolutePosition(lx + (d - logo.getScaledWidth()) / 2f, ly + (d - logo.getScaledHeight()) / 2f);
                    PdfContentByte logoCb = writer.getDirectContent();
                    logoCb.saveState();
                    logoCb.ellipse(cx - r, cy - r, cx + r, cy + r);
                    logoCb.clip();
                    logoCb.newPath();
                    logoCb.addImage(logo);
                    logoCb.restoreState();
                }
            }
            // a framed heart badge flanks "Bismillahir Rahmanir Rahim" on both sides, a bit taller
            // than the text, row-aligned with it
            try (InputStream is = MoneyReceiptPdf.class.getResourceAsStream("/pdf/heart-allah.jpg")) {
                String bismiText = kit.l("Bismillahir Rahmanir Rahim");
                // Bangla glyphs render noticeably smaller than Latin ones at the same point size, so
                // the Bangla line needs a bigger size to look the same weight next to the hearts;
                // its width is also measured off the actual rendered image, not guessed from Helvetica
                // metrics, which don't apply to Bangla text at all
                Element bismiEl = line(kit, bismiText, true, true, bn ? 14f : 9f, Color.BLACK, Element.ALIGN_CENTER, 0, 0);
                float textW = bismiEl instanceof Image bismiImg ? bismiImg.getScaledWidth() : textW(bismiText, true, 9f);
                float heartH = 16f, gap = 2f;
                byte[] heartBytes = is == null ? null : is.readAllBytes();
                Image heartL = heartBytes == null ? null : Image.getInstance(heartBytes);
                Image heartR = heartBytes == null ? null : Image.getInstance(heartBytes);
                if (heartL != null) heartL.scaleToFit(heartH, heartH);
                if (heartR != null) heartR.scaleToFit(heartH, heartH);
                float heartW = heartL == null ? 0 : heartL.getScaledWidth();
                // the bigger Bangla rendering can run wide enough to crowd the logo and the border —
                // keep the same comfortable side margin the (narrower) English line sits with, rather
                // than stretching the row out to the full slip width
                float sideMargin = 60f;
                float maxBlockW = kit.pageWidth() - 2 * sideMargin;
                float sidesW = heartL == null ? 6f : 2 * (gap + heartW) + 6f;
                if (textW + sidesW > maxBlockW && bismiEl instanceof Image bismiImgFit) {
                    bismiImgFit.scaleToFit(maxBlockW - sidesW, bismiImgFit.getScaledHeight());
                    textW = bismiImgFit.getScaledWidth();
                }
                PdfPTable bismi = new PdfPTable(heartL == null ? 1 : 3);
                bismi.setTotalWidth(heartL == null ? textW + 6f : textW + 2 * (gap + heartW) + 6f);
                bismi.setLockedWidth(true);
                bismi.setHorizontalAlignment(Element.ALIGN_CENTER);
                bismi.getDefaultCell().setBorder(Rectangle.NO_BORDER);
                PdfPCell textCell = new PdfPCell();
                textCell.setBorder(Rectangle.NO_BORDER);
                textCell.setVerticalAlignment(Element.ALIGN_MIDDLE);
                textCell.addElement(bismiEl instanceof Image bismiImg2
                    ? new Paragraph(new Chunk(bismiImg2, 0, 0, true))
                    : bismiEl);
                if (heartL != null) {
                    PdfPCell heartCellL = new PdfPCell();
                    heartCellL.setBorder(Rectangle.NO_BORDER);
                    heartCellL.setVerticalAlignment(Element.ALIGN_MIDDLE);
                    heartCellL.setPaddingRight(gap);
                    // a Chunk-wrapped image keeps its own small size in a cell; added directly, a cell
                    // with nothing else in it stretches a lone Image to fill the whole column
                    heartCellL.addElement(new Paragraph(new Chunk(heartL, 0, 0, true)));
                    bismi.addCell(heartCellL);
                }
                bismi.addCell(textCell);
                if (heartR != null) {
                    PdfPCell heartCellR = new PdfPCell();
                    heartCellR.setBorder(Rectangle.NO_BORDER);
                    heartCellR.setVerticalAlignment(Element.ALIGN_MIDDLE);
                    heartCellR.setPaddingLeft(gap);
                    heartCellR.addElement(new Paragraph(new Chunk(heartR, 0, 0, true)));
                    bismi.setWidths(new float[]{gap + heartW, textW, gap + heartW});
                    bismi.addCell(heartCellR);
                } else {
                    bismi.setWidths(new float[]{textW});
                }
                bismi.setSpacingAfter(3f);
                doc.add(bismi);
            }
            doc.add(line(kit, "MIM ENTERPRISE", true, false, 15, Color.BLACK, Element.ALIGN_CENTER, 0, 3));
            doc.add(line(kit, "1 No. City Corporation Market. Kawran Bazar, Tejgoan, Dhaka-1215.",
                false, false, 8.5f, Color.DARK_GRAY, Element.ALIGN_CENTER, 0, 0));
            if (isReceipt) {
                String spName = blank(v.get("salesperson_name"));
                String spMobile = blank(v.get("salesperson_mobile"));
                String spValue = spName.isEmpty() ? "" : spName + (spMobile.isEmpty() ? "" : " (" + spMobile + ")");
                doc.add(line(kit, kit.l("Salesperson") + " : " + spValue, false, false, 8.5f, Color.DARK_GRAY, Element.ALIGN_CENTER, 0, 0));
            }
            Image moneyReceiptImg = BanglaPdf.ovalRing(writer.getDirectContent(), kit.l(isReceipt ? "Money Receipt" : "Payment Voucher"),
                true, 12, Color.BLACK, GREEN, 16f, 4f, 1.2f);
            moneyReceiptImg.setAlignment(Element.ALIGN_CENTER);
            moneyReceiptImg.setSpacingBefore(4f);
            moneyReceiptImg.setSpacingAfter(5f);
            doc.add(moneyReceiptImg);

            // ---- MR No / MR Date (no watermark between them) ----
            float[] mrW = kit.cols(1f, 1f);
            PdfPTable mrRow = new PdfPTable(new float[]{1f, 1f});
            mrRow.setWidthPercentage(100);
            mrRow.setSpacingBefore(0f);
            PdfPCell mrNoCell = kit.cell(kit.l(isReceipt ? "MR NO" : "PV NO") + ": " + shortVoucherNo, true, false, 9.5f, Color.BLACK, Element.ALIGN_LEFT, mrW[0], 1f);
            mrNoCell.setBorder(Rectangle.NO_BORDER);
            String displayDate = PdfKit.date(day(v.get("payment_date"))).replace('/', '-');
            PdfPCell mrDateCell = kit.cell(kit.l("Date") + ": " + displayDate,
                true, false, 9.5f, Color.BLACK, Element.ALIGN_RIGHT, mrW[1], 1f);
            mrDateCell.setBorder(Rectangle.NO_BORDER);
            mrRow.addCell(mrNoCell); mrRow.addCell(mrDateCell);
            doc.add(mrRow);

            PdfPTable ruleT = new PdfPTable(1);
            ruleT.setWidthPercentage(100);
            PdfPCell ruleCell = new PdfPCell();
            ruleCell.setFixedHeight(1f);
            ruleCell.setBorder(Rectangle.BOTTOM);
            ruleCell.setBorderWidth(1.2f);
            ruleCell.setBorderColor(BLUE);
            ruleT.addCell(ruleCell);
            doc.add(ruleT);

            // ---- received-from / paid-to line — one centred, all-caps line: amount/Taka/party bold,
            // the preposition the only regular-weight word ----
            String fromLabel = kit.l(isReceipt ? "Alhamdulillah. Received with thanks" : "Alhamdulillah. Paid with thanks").toUpperCase();
            // the party's own name sits between the two tables further down, not in this sentence
            List<BanglaPdf.Run> fromRuns = bn
                ? List.of(
                    new BanglaPdf.Run(fromLabel + " ", true),
                    new BanglaPdf.Run(money(v.get("amount")) + " ", true),
                    new BanglaPdf.Run(kit.l("Taka") + "।", true))
                : List.of(
                    new BanglaPdf.Run(fromLabel + " ", true),
                    new BanglaPdf.Run(money(v.get("amount")) + " ", true),
                    new BanglaPdf.Run(kit.l("Taka").toUpperCase() + ".", true));
            Image fromImg = BanglaPdf.mixedLine(writer.getDirectContent(), new BanglaPdf.Cache(), fromRuns, 9.5f, Color.BLACK);
            // a long party name can make this line wider than the slip — shrink it to fit rather than
            // spill past the border
            if (fromImg.getScaledWidth() > kit.pageWidth())
                fromImg.scaleToFit(kit.pageWidth(), fromImg.getScaledHeight());
            fromImg.setAlignment(Element.ALIGN_CENTER);
            fromImg.setSpacingBefore(1.5f);
            fromImg.setSpacingAfter(1.5f);
            doc.add(fromImg);
            if (isReceipt)
                doc.add(line(kit, kit.l("MIM Enterprise is very glad to receive your payment. Thank you."),
                    false, false, 9f, Color.DARK_GRAY, Element.ALIGN_CENTER, 0, 1.5f));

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

            // ---- cheque no (only when there's an actual cheque) / drawn on — cash has neither, so no row ----
            PdfPTable dRow = null;
            if (hasCheque) {
                float[] dW = kit.cols(2.2f, 4.4f);
                dRow = new PdfPTable(new float[]{2.2f, 4.4f});
                dRow.setWidthPercentage(100);
                dRow.setSpacingBefore(0f);
                PdfPCell d2 = kit.cell(kit.l("Cheque no.") + " : " + chequeNo, false, false, 9f, Color.BLACK, Element.ALIGN_LEFT, dW[0], 1.5f);
                d2.setBorder(Rectangle.NO_BORDER);
                PdfPCell d3 = kit.cell(kit.l("Bank/Branch") + " : " + drawnOn, false, false, 9f, Color.BLACK, Element.ALIGN_LEFT, dW[1], 1.5f);
                d3.setBorder(Rectangle.NO_BORDER);
                dRow.addCell(d2); dRow.addCell(d3);
            } else if (bank) {
                float[] dW = kit.cols(1f);
                dRow = new PdfPTable(new float[]{1f});
                dRow.setWidthPercentage(100);
                dRow.setSpacingBefore(0f);
                PdfPCell d3 = kit.cell(kit.l("Bank/Branch") + " : " + drawnOn, false, false, 9.5f, Color.BLACK, Element.ALIGN_LEFT, dW[0], 1.5f);
                d3.setBorder(Rectangle.NO_BORDER);
                dRow.addCell(d3);
            }
            if (dRow != null) doc.add(dRow);

            // ---- bill no / amount / days (received date - bill date), one row per bill settled —
            // content-sized (not full width) so it can sit beside the balance box further down ----
            PdfPTable billTbl = null;
            float billTblW = 0f;
            // what this payment didn't settle on any bill stays as advance/on-account credit, ready to
            // apply to a future bill — shown as its own row so the table's amounts foot to the full
            // payment, instead of quietly dropping the un-applied part
            BigDecimal paidTotal = v.get("amount") instanceof BigDecimal b ? b : BigDecimal.ZERO;
            BigDecimal allocatedTotal = allocs.stream()
                .map(a -> a.get("amount") instanceof BigDecimal b ? b : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal advance = paidTotal.subtract(allocatedTotal);
            boolean hasAdvance = advance.compareTo(new BigDecimal("0.005")) > 0;
            if (!allocs.isEmpty() || hasAdvance) {
                LocalDate paymentDate = day(v.get("payment_date"));
                String[] billHead = {"Bill No", "Amount", "Days", "Status"};
                float billNoW = textW(kit.l(billHead[0]), true, 8.5f);
                float billAmtW = textW(kit.l(billHead[1]), true, 8.5f);
                float billDaysW = textW(kit.l(billHead[2]), true, 8.5f);
                float billStatusW = Math.max(textW(kit.l(billHead[3]), true, 8.5f),
                    Math.max(textW(kit.l("Paid"), false, 9f), textW(kit.l("Partial"), false, 9f)));
                for (Map<String, Object> a : allocs) {
                    billNoW = Math.max(billNoW, textW(blank(a.get("doc_no")), false, 9f));
                    billAmtW = Math.max(billAmtW, textW(money(a.get("amount")), false, 9f));
                }
                if (hasAdvance) {
                    billNoW = Math.max(billNoW, textW(kit.l("Advance / on account"), false, 9f));
                    billAmtW = Math.max(billAmtW, textW(money(advance), false, 9f));
                }
                billNoW += 2 * 2.5f + 4f;
                billAmtW += 2 * 2.5f + 4f;
                billDaysW += 2 * 2.5f + 4f;
                billStatusW += 2 * 2.5f + 4f;
                billTblW = billNoW + billAmtW + billDaysW + billStatusW;
                float[] billW = {billNoW, billAmtW, billDaysW, billStatusW};
                billTbl = new PdfPTable(billW);
                billTbl.setTotalWidth(billTblW);
                billTbl.setLockedWidth(true);
                for (int i = 0; i < billHead.length; i++) {
                    int hAlign = i == 0 ? Element.ALIGN_LEFT : i == 1 ? Element.ALIGN_RIGHT : Element.ALIGN_CENTER;
                    PdfPCell h = kit.cell(kit.l(billHead[i]), true, 8.5f, Color.BLACK, hAlign, billW[i], 2.5f);
                    h.setBackgroundColor(PdfKit.TINT);
                    h.setBorderColor(Color.GRAY);
                    billTbl.addCell(h);
                }
                for (Map<String, Object> a : allocs) {
                    LocalDate billDate = day(a.get("doc_date"));
                    long days = paymentDate != null && billDate != null ? ChronoUnit.DAYS.between(billDate, paymentDate) : 0;
                    // the bill is "Paid" once everything ever allocated to it covers its full amount;
                    // short of that, this entry is only a part-payment "Deposit" against it
                    BigDecimal billAmount = a.get("bill_amount") instanceof BigDecimal b ? b : BigDecimal.ZERO;
                    BigDecimal billPaid = a.get("bill_paid") instanceof BigDecimal b ? b : BigDecimal.ZERO;
                    String status = kit.l(billPaid.compareTo(billAmount) >= 0 ? "Paid" : "Partial");
                    PdfPCell c1 = kit.cell(blank(a.get("doc_no")), false, 9f, Color.BLACK, Element.ALIGN_LEFT, billW[0], 2.5f);
                    c1.setBorderColor(Color.LIGHT_GRAY);
                    PdfPCell c2 = kit.cell(money(a.get("amount")), false, 9f, Color.BLACK, Element.ALIGN_RIGHT, billW[1], 2.5f);
                    c2.setBorderColor(Color.LIGHT_GRAY);
                    PdfPCell c3 = kit.cell(String.valueOf(days), false, 9f, Color.BLACK, Element.ALIGN_CENTER, billW[2], 2.5f);
                    c3.setBorderColor(Color.LIGHT_GRAY);
                    PdfPCell c4 = kit.cell(status, false, 9f, Color.BLACK, Element.ALIGN_CENTER, billW[3], 2.5f);
                    c4.setBorderColor(Color.LIGHT_GRAY);
                    billTbl.addCell(c1); billTbl.addCell(c2); billTbl.addCell(c3); billTbl.addCell(c4);
                }
                if (hasAdvance) {
                    PdfPCell a1 = kit.cell(kit.l("Advance / on account"), false, 9f, Color.BLACK, Element.ALIGN_LEFT, billW[0], 2.5f);
                    a1.setBorderColor(Color.LIGHT_GRAY);
                    PdfPCell a2 = kit.cell(money(advance), false, 9f, Color.BLACK, Element.ALIGN_RIGHT, billW[1], 2.5f);
                    a2.setBorderColor(Color.LIGHT_GRAY);
                    PdfPCell a3 = kit.cell("-", false, 9f, Color.BLACK, Element.ALIGN_CENTER, billW[2], 2.5f);
                    a3.setBorderColor(Color.LIGHT_GRAY);
                    PdfPCell a4 = kit.cell("-", false, 9f, Color.BLACK, Element.ALIGN_CENTER, billW[3], 2.5f);
                    a4.setBorderColor(Color.LIGHT_GRAY);
                    billTbl.addCell(a1); billTbl.addCell(a2); billTbl.addCell(a3); billTbl.addCell(a4);
                }
            }

            // ---- previous balance / this deposit / balance due — same running-balance idea as the
            // sales invoice's balance box, using the receivable as it stood right before/after this
            // receipt's own posting (not today's live balance, which may have moved since). A visible-
            // bordered 2-column x 3-row table, left column left-aligned, amounts right-aligned, with
            // CASH/CHEQUE called out in bold on the deposit row (nested borderless row inside that one
            // label cell, since a single rasterised Bangla cell can't mix bold and normal text itself). ----
            // the supplier's ledger account is a liability (credit-normal), the opposite of the
            // customer's receivable (debit-normal) — flip so "owed to the party" is positive either way
            BigDecimal before = v.get("balance_before") instanceof BigDecimal b ? (isReceipt ? b : b.negate()) : BigDecimal.ZERO;
            BigDecimal after = v.get("balance_after") instanceof BigDecimal b ? (isReceipt ? b : b.negate()) : BigDecimal.ZERO;
            Color GRID = Color.GRAY;
            float pad = 1.8f;

            String prevText = kit.l(before.signum() < 0 ? "Advance Balance" : "Previous Balance");
            String dueText = kit.l(after.signum() < 0 ? "Advance Balance" : "Balance Due");
            String depositWord = bank ? (bn ? "চেক" : "CHEQUE") : (bn ? "ক্যাশ" : "CASH");
            String restText = " " + kit.l(isReceipt ? "Deposit" : "Payment");
            List<BanglaPdf.Run> depRuns = List.of(
                new BanglaPdf.Run(displayDate + " ", false), new BanglaPdf.Run(depositWord, true), new BanglaPdf.Run(restText, false));
            float depRowW = textW(displayDate + " ", false, 9.5f) + textW(depositWord, true, 9.5f) + textW(restText, false, 9.5f) + 1.5f;
            float labelContentW = Math.max(depRowW, Math.max(textW(prevText, true, 9.5f), textW(dueText, true, 9.5f)));
            float labelW = labelContentW + 2 * pad + 2f;

            float amtContentW = Math.max(textW(money(before.abs()), true, 9.5f),
                Math.max(textW(money(v.get("amount")), false, 9.5f), textW(money(after.abs()), true, 9.5f)));
            float amtW = amtContentW + 2 * pad + 2f;
            float boxW = labelW + amtW;

            PdfPTable acct = new PdfPTable(new float[]{labelW, amtW});
            acct.setTotalWidth(boxW);
            acct.setLockedWidth(true);
            acct.setHorizontalAlignment(billTbl != null ? Element.ALIGN_LEFT : Element.ALIGN_CENTER);
            acct.setSpacingBefore(billTbl != null ? 0f : 4f);

            String[] acctHead = {"Description", "Amount"};
            float[] acctHeadW = {labelW, amtW};
            for (int i = 0; i < acctHead.length; i++) {
                PdfPCell h = kit.cell(kit.l(acctHead[i]), true, 8.5f, Color.BLACK, i == 0 ? Element.ALIGN_LEFT : Element.ALIGN_RIGHT, acctHeadW[i], pad);
                h.setBorder(Rectangle.BOX);
                h.setBorderColor(GRID);
                h.setBackgroundColor(PdfKit.TINT);
                acct.addCell(h);
            }

            PdfPCell prevLabel = kit.cell(prevText, true, false, 9.5f, Color.BLACK, Element.ALIGN_LEFT, labelW, pad);
            prevLabel.setBorder(Rectangle.BOX);
            prevLabel.setBorderColor(GRID);
            PdfPCell prevAmt = kit.cell(money(before.abs()), true, false, 9.5f, Color.BLACK, Element.ALIGN_RIGHT, amtW, pad);
            prevAmt.setBorder(Rectangle.BOX);
            prevAmt.setBorderColor(GRID);
            acct.addCell(prevLabel); acct.addCell(prevAmt);

            // one unified image, date/word/"Deposit" on a single shared baseline — rendering them as
            // separate cells let the bold Bangla word visibly bob up/down against its neighbours.
            Image depImg = BanglaPdf.mixedLine(writer.getDirectContent(), new BanglaPdf.Cache(), depRuns, 9.5f, Color.BLACK);
            PdfPCell depLabel = new PdfPCell(depImg, false);
            depLabel.setBorder(Rectangle.BOX);
            depLabel.setBorderColor(GRID);
            depLabel.setPadding(pad);
            depLabel.setHorizontalAlignment(Element.ALIGN_LEFT);
            depLabel.setVerticalAlignment(Element.ALIGN_MIDDLE);
            PdfPCell depAmt = kit.cell(money(v.get("amount")), false, false, 9.5f, Color.BLACK, Element.ALIGN_RIGHT, amtW, pad);
            depAmt.setBorder(Rectangle.BOX);
            depAmt.setBorderColor(GRID);
            acct.addCell(depLabel); acct.addCell(depAmt);

            PdfPCell dueLabel = kit.cell(dueText, true, false, 9.5f, Color.BLACK, Element.ALIGN_LEFT, labelW, pad);
            dueLabel.setBorder(Rectangle.BOX);
            dueLabel.setBorderColor(GRID);
            PdfPCell dueAmt = kit.cell(money(after.abs()), true, false, 9.5f, Color.BLACK, Element.ALIGN_RIGHT, amtW, pad);
            dueAmt.setBorder(Rectangle.BOX);
            dueAmt.setBorderColor(GRID);
            acct.addCell(dueLabel); acct.addCell(dueAmt);

            // ---- balance table (left) and bill table (right) side by side when there's a bill table,
            // with the party's own name centred in the gap between them; else the balance table alone,
            // centered — no signature is collected on this slip ----
            if (billTbl != null) {
                float sidePad = 6f;
                float midW = Math.max(40f, kit.pageWidth() - boxW - billTblW - 2 * sidePad);
                Image nameImg = BanglaPdf.mixedLine(writer.getDirectContent(), new BanglaPdf.Cache(),
                    List.of(new BanglaPdf.Run(partyName, true)), 9.5f, Color.BLACK);
                if (nameImg.getScaledWidth() > midW - 8f)
                    nameImg.scaleToFit(midW - 8f, nameImg.getScaledHeight());
                nameImg.setAlignment(Element.ALIGN_CENTER);
                PdfPTable sideBySide = new PdfPTable(new float[]{sidePad, boxW, midW, billTblW, sidePad});
                sideBySide.setTotalWidth(kit.pageWidth());
                sideBySide.setLockedWidth(true);
                sideBySide.setSpacingBefore(2f);
                PdfPCell padL = new PdfPCell(); padL.setBorder(Rectangle.NO_BORDER);
                PdfPCell acctCell = new PdfPCell(acct);
                acctCell.setBorder(Rectangle.NO_BORDER);
                acctCell.setPadding(0f);
                PdfPCell nameCell = new PdfPCell();
                nameCell.setBorder(Rectangle.NO_BORDER);
                nameCell.setHorizontalAlignment(Element.ALIGN_CENTER);
                nameCell.setVerticalAlignment(Element.ALIGN_MIDDLE);
                nameCell.addElement(new Paragraph(new Chunk(nameImg, 0, 0, true)));
                PdfPCell billCell = new PdfPCell(billTbl);
                billCell.setBorder(Rectangle.NO_BORDER);
                billCell.setPadding(0f);
                PdfPCell padR = new PdfPCell(); padR.setBorder(Rectangle.NO_BORDER);
                sideBySide.addCell(padL);
                sideBySide.addCell(acctCell);
                sideBySide.addCell(nameCell);
                sideBySide.addCell(billCell);
                sideBySide.addCell(padR);
                doc.add(sideBySide);
            } else {
                doc.add(acct);
            }

            // ---- computer-generated note + footer: single bottom-right note, religious reminder above
            // it — absolute-positioned Images (direct PdfContentByte calls interleaved with
            // Document.add() corrupt this slip's content stream, dropping everything drawn that way).
            // Pinned just above the border when the content above leaves room; when a long bill table
            // pushes the balance box further down, the whole block follows it instead of overlapping ----
            String noteText = kit.l(isReceipt ? "This Money Receipt Is Computer-Generated. Therefore, No Signature Is Required."
                : "This Payment Voucher Is Computer-Generated. Therefore, No Signature Is Required.");
            Image noteImg = kit.paraAt(noteText, false, 7.5f, Color.GRAY, Element.ALIGN_CENTER, MARGIN, 0);
            String[] footerLines = {
                kit.l("Speak the truth, Establish Namaz (Salah), and pay Zakat."),
                kit.l("Mim Enterprise is always with you.")
            };
            Image[] footerImgs = new Image[footerLines.length];
            footerImgs[0] = kit.paraAt(footerLines[0], true, 8f, Color.BLACK, Element.ALIGN_CENTER, MARGIN, 0);
            footerImgs[1] = kit.paraAt(footerLines[1], true, 9f, Color.DARK_GRAY, Element.ALIGN_CENTER, MARGIN, 0);
            float noteBottomPad = 3f, rowGap = 3f;
            float blockH = noteImg.getScaledHeight() + rowGap;
            for (Image img : footerImgs) blockH += img.getScaledHeight() + rowGap;
            float pinnedNoteY = OUTER_INSET + innerGap + noteBottomPad;
            float contentBottomY = writer.getVerticalPosition(true) - 4f;
            float noteY = Math.max(MARGIN_BOTTOM, Math.min(pinnedNoteY, contentBottomY - blockH));

            noteImg.setAbsolutePosition(MARGIN, noteY);
            doc.add(noteImg);
            float y = noteY + noteImg.getScaledHeight() + rowGap;
            for (int i = footerLines.length - 1; i >= 0; i--) {
                Image footerImg = footerImgs[i];
                footerImg.setAbsolutePosition(MARGIN, y);
                doc.add(footerImg);
                y += footerImg.getScaledHeight() + rowGap;
            }

            doc.close();
            return out.toByteArray();
        } catch (DocumentException | java.io.IOException e) {
            throw new ApiException("Failed to generate money receipt");
        }
    }

    private static Element line(PdfKit kit, String text, boolean bold, boolean italic, float size, Color color, int align, float before, float after) {
        return kit.para(text, bold, italic, size, color, align, before, after);
    }

    /** Light background, white borderless-looking card headed by a solid navy bar — the "Anis style"
     *  card look, built from plain cells (square corners) rather than true rounded shapes. */
    private static PdfPCell anisHeaderCell(PdfKit kit, String text, int align, float w, float h) {
        return anisHeaderCell(kit, text, align, w, h, 8.5f);
    }

    private static PdfPCell anisHeaderCell(PdfKit kit, String text, int align, float w, float h, float size) {
        PdfPCell c = kit.cell(text, true, false, size, Color.WHITE, align, w, 0f);
        c.setFixedHeight(h);
        c.setBackgroundColor(A_NAVY);
        c.setBorder(Rectangle.NO_BORDER);
        c.setVerticalAlignment(Element.ALIGN_MIDDLE);
        return c;
    }

    private static byte[] renderAnis(Map<String, Object> v, List<Map<String, Object>> allocs, BigDecimal balance, boolean bn) {
        try {
            float margin = 6f;
            Document doc = new Document(new Rectangle(PAGE_W, PAGE_H), margin, margin, margin, margin);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfWriter writer = PdfWriter.getInstance(doc, out);
            PdfKit.printActualSize(writer);
            doc.open();
            PdfKit kit = new PdfKit(bn, doc, writer);

            // page tint + navy/gold accent bars top and bottom, drawn once before any flowed content
            PdfContentByte bg = writer.getDirectContentUnder();
            bg.setColorFill(A_PAGE_BG);
            bg.rectangle(0, 0, PAGE_W, PAGE_H);
            bg.fill();
            float barH = 3f, goldH = 1.5f;
            bg.setColorFill(A_NAVY);
            bg.rectangle(0, PAGE_H - barH, PAGE_W, barH);
            bg.rectangle(0, 0, PAGE_W, barH);
            bg.fill();
            bg.setColorFill(A_GOLD);
            bg.rectangle(0, PAGE_H - barH - goldH, PAGE_W, goldH);
            bg.rectangle(0, barH, PAGE_W, goldH);
            bg.fill();

            boolean isReceipt = "IN".equals(v.get("direction"));
            String shortVoucherNo = shortNo((String) v.get("voucher_no"));
            String partyName = kit.name((String) v.get("party_name_bn"), (String) v.get("party_name"));
            String partyCode = String.valueOf(v.get("party_code"));
            boolean bank = "BANK".equals(v.get("method"));
            String displayDate = PdfKit.date(day(v.get("payment_date"))).replace('/', '-');
            float pageW = kit.pageWidth();

            doc.add(line(kit, "— " + kit.l("Bismillahir Rahmanir Rahim") + " —", true, false, 9f, A_NAVY, Element.ALIGN_CENTER, 0f, 3f));

            // ---- header row: logo (absolute, circle-clipped) | company block | title pill + receipt no/date ----
            float logoD = 46f, metaW = 150f, gap = 8f;
            float companyW = pageW - logoD - metaW - 2 * gap;
            try (InputStream is = MoneyReceiptPdf.class.getResourceAsStream("/pdf/me-logo.jpg")) {
                if (is != null) {
                    Image logo = Image.getInstance(is.readAllBytes());
                    logo.scaleToFit(logoD, logoD);
                    float lx = margin, ly = writer.getVerticalPosition(true) - logoD;
                    float cx = lx + logoD / 2f, cy = ly + logoD / 2f, r = logoD / 2f;
                    logo.setAbsolutePosition(lx + (logoD - logo.getScaledWidth()) / 2f, ly + (logoD - logo.getScaledHeight()) / 2f);
                    PdfContentByte logoCb = writer.getDirectContent();
                    logoCb.saveState();
                    logoCb.ellipse(cx - r, cy - r, cx + r, cy + r);
                    logoCb.clip();
                    logoCb.newPath();
                    logoCb.addImage(logo);
                    logoCb.restoreState();
                }
            }
            PdfPTable headerRow = new PdfPTable(new float[]{logoD, companyW, metaW});
            headerRow.setTotalWidth(pageW);
            headerRow.setLockedWidth(true);
            PdfPCell logoSpacer = new PdfPCell();
            logoSpacer.setFixedHeight(logoD);
            logoSpacer.setBorder(Rectangle.NO_BORDER);
            headerRow.addCell(logoSpacer);

            PdfPTable companyBlock = new PdfPTable(1);
            companyBlock.setWidthPercentage(100);
            PdfPCell nameC = kit.cell("MIM ENTERPRISE", true, false, 14f, A_NAVY, Element.ALIGN_LEFT, companyW, 0f);
            nameC.setBorder(Rectangle.NO_BORDER);
            companyBlock.addCell(nameC);
            PdfPCell addrC = kit.cell("1 No. City Corporation Market. Kawran Bazar, Tejgoan, Dhaka-1215.",
                false, false, 7.5f, A_GRAY_TXT, Element.ALIGN_LEFT, companyW, 0f);
            addrC.setBorder(Rectangle.NO_BORDER);
            companyBlock.addCell(addrC);
            if (isReceipt) {
                String spName = blank(v.get("salesperson_name"));
                String spMobile = blank(v.get("salesperson_mobile"));
                String spLine = spName.isEmpty() ? "" : kit.l("Salesperson") + ": " + spName + (spMobile.isEmpty() ? "" : "   " + spMobile);
                if (!spLine.isEmpty()) {
                    PdfPCell spC = kit.cell(spLine, false, false, 7.5f, A_GRAY_TXT, Element.ALIGN_LEFT, companyW, 0f);
                    spC.setBorder(Rectangle.NO_BORDER);
                    companyBlock.addCell(spC);
                }
            }
            PdfPCell companyCell = new PdfPCell(companyBlock);
            companyCell.setBorder(Rectangle.NO_BORDER);
            companyCell.setPaddingLeft(gap);
            companyCell.setVerticalAlignment(Element.ALIGN_MIDDLE);
            headerRow.addCell(companyCell);

            PdfPTable metaBlock = new PdfPTable(1);
            metaBlock.setWidthPercentage(100);
            Image titlePill = BanglaPdf.pill(writer.getDirectContent(), kit.l(isReceipt ? "Money Receipt" : "Payment Voucher").toUpperCase(),
                true, 9f, Color.WHITE, A_NAVY, null, 10f, 4f, A_GOLD);
            titlePill.setAlignment(Element.ALIGN_CENTER);
            titlePill.setSpacingAfter(4f);
            PdfPCell pillC = new PdfPCell();
            pillC.setBorder(Rectangle.NO_BORDER);
            pillC.addElement(new Paragraph(new Chunk(titlePill, 0, 0, true)));
            pillC.setHorizontalAlignment(Element.ALIGN_CENTER);
            metaBlock.addCell(pillC);

            PdfPTable noDateBox = new PdfPTable(new float[]{1f, 1f});
            noDateBox.setTotalWidth(metaW);
            noDateBox.setLockedWidth(true);
            PdfPTable noCol = new PdfPTable(1);
            noCol.setWidthPercentage(100);
            PdfPCell noLbl = kit.cell(kit.l(isReceipt ? "Receipt No" : "Voucher No").toUpperCase(), false, false, 6f, A_GRAY_TXT, Element.ALIGN_CENTER, metaW / 2, 0f);
            noLbl.setBorder(Rectangle.NO_BORDER);
            noCol.addCell(noLbl);
            PdfPCell noVal = kit.cell(shortVoucherNo, true, false, 9f, A_NAVY, Element.ALIGN_CENTER, metaW / 2, 0f);
            noVal.setBorder(Rectangle.NO_BORDER);
            noVal.setPaddingTop(1f);
            noCol.addCell(noVal);
            PdfPTable dateCol = new PdfPTable(1);
            dateCol.setWidthPercentage(100);
            PdfPCell dtLbl = kit.cell(kit.l(isReceipt ? "Receipt Date" : "Voucher Date").toUpperCase(), false, false, 6f, A_GRAY_TXT, Element.ALIGN_CENTER, metaW / 2, 0f);
            dtLbl.setBorder(Rectangle.NO_BORDER);
            dateCol.addCell(dtLbl);
            PdfPCell dtVal = kit.cell(displayDate, true, false, 9f, A_NAVY, Element.ALIGN_CENTER, metaW / 2, 0f);
            dtVal.setBorder(Rectangle.NO_BORDER);
            dtVal.setPaddingTop(1f);
            dateCol.addCell(dtVal);
            PdfPCell noCell2 = new PdfPCell(noCol);
            noCell2.setBorder(Rectangle.BOX);
            noCell2.setBorderColor(A_BORDER);
            noCell2.setPadding(4f);
            PdfPCell dateCell2 = new PdfPCell(dateCol);
            dateCell2.setBorder(Rectangle.TOP | Rectangle.BOTTOM | Rectangle.RIGHT);
            dateCell2.setBorderColor(A_BORDER);
            dateCell2.setPadding(4f);
            noDateBox.addCell(noCell2);
            noDateBox.addCell(dateCell2);
            PdfPCell noDateCell = new PdfPCell(noDateBox);
            noDateCell.setBorder(Rectangle.NO_BORDER);
            noDateCell.setPadding(0f);
            metaBlock.addCell(noDateCell);
            PdfPCell metaCell = new PdfPCell(metaBlock);
            metaCell.setBorder(Rectangle.NO_BORDER);
            metaCell.setVerticalAlignment(Element.ALIGN_MIDDLE);
            headerRow.addCell(metaCell);
            doc.add(headerRow);

            PdfPTable ruleT = new PdfPTable(1);
            ruleT.setWidthPercentage(100);
            ruleT.setSpacingBefore(2f);
            PdfPCell ruleCell = new PdfPCell();
            ruleCell.setFixedHeight(1f);
            ruleCell.setBorder(Rectangle.BOTTOM);
            ruleCell.setBorderWidth(1f);
            ruleCell.setBorderColor(A_BORDER);
            ruleT.addCell(ruleCell);
            doc.add(ruleT);

            // ---- received-with-thanks (left) / amount card (right) ----
            BigDecimal amount = v.get("amount") instanceof BigDecimal b ? b : BigDecimal.ZERO;
            float leftW = pageW * 0.52f, rightW = pageW - leftW;

            PdfPTable leftBlock = new PdfPTable(1);
            leftBlock.setWidthPercentage(100);
            PdfPCell recvLabel = kit.cell(kit.l("Received With Thanks From").toUpperCase(), false, false, 7f, A_GRAY_TXT, Element.ALIGN_LEFT, leftW, 0f);
            recvLabel.setBorder(Rectangle.NO_BORDER);
            leftBlock.addCell(recvLabel);
            PdfPCell partyC = kit.cell(partyName + "  [" + partyCode + "]", true, false, 11f, Color.BLACK, Element.ALIGN_LEFT, leftW, 0f);
            partyC.setBorder(Rectangle.NO_BORDER);
            partyC.setPaddingTop(1f);
            leftBlock.addCell(partyC);
            if (isReceipt) {
                PdfPCell thanksC = kit.cell(kit.l("MIM Enterprise is very glad to receive your payment. Thank you."),
                    false, true, 7.5f, A_GRAY_TXT, Element.ALIGN_LEFT, leftW, 0f);
                thanksC.setBorder(Rectangle.NO_BORDER);
                thanksC.setPaddingTop(2f);
                leftBlock.addCell(thanksC);
            }
            PdfPCell leftCell = new PdfPCell(leftBlock);
            leftCell.setBorder(Rectangle.NO_BORDER);
            leftCell.setVerticalAlignment(Element.ALIGN_MIDDLE);

            PdfPTable amtCard = new PdfPTable(new float[]{0.55f, 0.45f});
            amtCard.setWidthPercentage(100);
            PdfPCell statusC = kit.cell(kit.l(isReceipt ? "Alhamdulillah - Payment Received" : "Alhamdulillah - Payment Made").toUpperCase(),
                true, false, 8f, A_GREEN_TXT, Element.ALIGN_LEFT, rightW * 0.55f, 6f);
            statusC.setBorder(Rectangle.NO_BORDER);
            statusC.setColspan(2);
            amtCard.addCell(statusC);
            String modeWord = bank ? kit.l("Bank Transfer") : kit.l("Cash");
            PdfPCell modeC = kit.cell(kit.l("Mode") + ": " + modeWord + " " + kit.l(isReceipt ? "Deposit" : "Payment"),
                false, false, 8f, Color.DARK_GRAY, Element.ALIGN_LEFT, rightW * 0.6f, 6f);
            modeC.setBorder(Rectangle.NO_BORDER);
            modeC.setPaddingTop(0f);
            amtCard.addCell(modeC);
            Image amtWord = BanglaPdf.mixedLine(writer.getDirectContent(), new BanglaPdf.Cache(), List.of(
                new BanglaPdf.Run(money(amount) + " ", true), new BanglaPdf.Run(kit.l("Taka").toUpperCase(), true)), 14f, Color.BLACK);
            // a large amount can run wider than its own column — shrink rather than bleed past the card border
            float amtColW = rightW * 0.45f - 12f;
            if (amtWord.getScaledWidth() > amtColW)
                amtWord.scaleToFit(amtColW, amtWord.getScaledHeight());
            PdfPCell amtC = new PdfPCell();
            amtC.setBorder(Rectangle.NO_BORDER);
            amtC.setHorizontalAlignment(Element.ALIGN_RIGHT);
            amtC.addElement(new Paragraph(new Chunk(amtWord, 0, 0, true)));
            amtCard.addCell(amtC);
            PdfPCell wordsC = kit.cell(amountInWords(amount), false, true, 6.5f, A_GRAY_TXT, Element.ALIGN_LEFT, rightW, 6f);
            wordsC.setBorder(Rectangle.NO_BORDER);
            wordsC.setPaddingTop(1f);
            wordsC.setColspan(2);
            amtCard.addCell(wordsC);
            PdfPCell amtCardCell = new PdfPCell(amtCard);
            amtCardCell.setBorder(Rectangle.BOX);
            amtCardCell.setBorderColor(A_GREEN_BORDER);
            amtCardCell.setBorderWidth(1f);
            amtCardCell.setPadding(2f);
            amtCardCell.setBackgroundColor(Color.WHITE);

            PdfPTable thanksRow = new PdfPTable(new float[]{leftW, rightW});
            thanksRow.setTotalWidth(pageW);
            thanksRow.setLockedWidth(true);
            thanksRow.setSpacingBefore(4f);
            leftCell.setPaddingRight(gap);
            thanksRow.addCell(leftCell);
            thanksRow.addCell(amtCardCell);
            doc.add(thanksRow);

            // ---- bill allocations + unallocated advance, same business logic as the classic slip ----
            BigDecimal allocatedTotal = allocs.stream()
                .map(a -> a.get("amount") instanceof BigDecimal b ? b : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal advance = amount.subtract(allocatedTotal);
            boolean hasAdvance = advance.compareTo(new BigDecimal("0.005")) > 0;
            boolean hasBills = !allocs.isEmpty() || hasAdvance;
            int billedCount = allocs.size();

            // ---- account summary card (left) ----
            BigDecimal before = v.get("balance_before") instanceof BigDecimal b ? (isReceipt ? b : b.negate()) : BigDecimal.ZERO;
            BigDecimal after = v.get("balance_after") instanceof BigDecimal b ? (isReceipt ? b : b.negate()) : BigDecimal.ZERO;
            String prevText = kit.l(before.signum() < 0 ? "Advance Balance" : "Previous Balance");
            String dueText = kit.l(after.signum() < 0 ? "Advance Balance" : "Balance Due");
            float cardW = hasBills ? pageW * 0.46f : pageW * 0.7f;
            float lblW = cardW * 0.6f, valW = cardW - lblW;

            PdfPTable acctCard = new PdfPTable(new float[]{lblW, valW});
            acctCard.setTotalWidth(cardW);
            acctCard.setLockedWidth(true);
            PdfPCell acctHead1 = anisHeaderCell(kit, kit.l("Account Summary").toUpperCase(), Element.ALIGN_LEFT, lblW, 13f);
            PdfPCell acctHead2 = anisHeaderCell(kit, kit.l("Amount") + " (BDT)", Element.ALIGN_RIGHT, valW, 13f);
            acctCard.addCell(acctHead1); acctCard.addCell(acctHead2);
            PdfPCell prevLbl = kit.cell(prevText, false, false, 8.5f, Color.BLACK, Element.ALIGN_LEFT, lblW, 3f);
            prevLbl.setBorder(Rectangle.BOTTOM); prevLbl.setBorderColor(A_BORDER); prevLbl.setBackgroundColor(Color.WHITE);
            PdfPCell prevVal = kit.cell(money(before.abs()), true, false, 9f, Color.BLACK, Element.ALIGN_RIGHT, valW, 3f);
            prevVal.setBorder(Rectangle.BOTTOM); prevVal.setBorderColor(A_BORDER); prevVal.setBackgroundColor(Color.WHITE);
            acctCard.addCell(prevLbl); acctCard.addCell(prevVal);
            String depWord = bank ? kit.l("Bank Transfer") : kit.l("Cash");
            PdfPCell depLbl = new PdfPCell();
            depLbl.setBorder(Rectangle.BOTTOM); depLbl.setBorderColor(A_BORDER); depLbl.setBackgroundColor(A_GREEN_BG);
            depLbl.setPadding(3f);
            depLbl.addElement(line(kit, depWord + " " + kit.l(isReceipt ? "Deposit" : "Payment"), true, false, 8.5f, A_GREEN_TXT, Element.ALIGN_LEFT, 0, 0));
            depLbl.addElement(line(kit, displayDate, false, false, 7f, A_GRAY_TXT, Element.ALIGN_LEFT, 0, 0));
            PdfPCell depVal = kit.cell("- " + money(amount), true, false, 9f, A_GREEN_TXT, Element.ALIGN_RIGHT, valW, 3f);
            depVal.setBorder(Rectangle.BOTTOM); depVal.setBorderColor(A_BORDER); depVal.setBackgroundColor(A_GREEN_BG);
            acctCard.addCell(depLbl); acctCard.addCell(depVal);
            PdfPCell dueLbl = kit.cell(dueText.toUpperCase(), true, false, 8.5f, A_NAVY, Element.ALIGN_LEFT, lblW, 3f);
            dueLbl.setBorder(Rectangle.NO_BORDER); dueLbl.setBackgroundColor(Color.WHITE);
            PdfPCell dueVal = kit.cell(money(after.abs()), true, false, 10.5f, A_NAVY, Element.ALIGN_RIGHT, valW, 3f);
            dueVal.setBorder(Rectangle.NO_BORDER); dueVal.setBackgroundColor(Color.WHITE);
            acctCard.addCell(dueLbl); acctCard.addCell(dueVal);
            PdfPCell acctCardCell = new PdfPCell(acctCard);
            acctCardCell.setBorder(Rectangle.BOX);
            acctCardCell.setBorderColor(A_BORDER);
            acctCardCell.setPadding(0f);
            acctCardCell.setHorizontalAlignment(Element.ALIGN_CENTER);

            if (hasBills) {
                // ---- settled bills & invoices card (right) ----
                float billW = pageW - cardW - gap;
                String[] heads = {"Bill No", "Amount", "Days", "Status"};
                float c0 = billW * 0.42f, c1 = billW * 0.22f, c2 = billW * 0.11f, c3 = billW - c0 - c1 - c2;
                PdfPTable billCard = new PdfPTable(new float[]{c0, c1, c2, c3});
                billCard.setTotalWidth(billW);
                billCard.setLockedWidth(true);
                PdfPCell bh0 = anisHeaderCell(kit, kit.l(heads[0]).toUpperCase(), Element.ALIGN_LEFT, c0, 13f);
                PdfPCell bh1 = anisHeaderCell(kit, kit.l(heads[1]).toUpperCase(), Element.ALIGN_RIGHT, c1, 13f);
                PdfPCell bh2 = anisHeaderCell(kit, kit.l(heads[2]).toUpperCase(), Element.ALIGN_CENTER, c2, 13f);
                PdfPCell bh3 = anisHeaderCell(kit, billedCount + " " + kit.l("Cleared"), Element.ALIGN_RIGHT, c3, 13f, 7f);
                billCard.addCell(bh0); billCard.addCell(bh1); billCard.addCell(bh2); billCard.addCell(bh3);

                LocalDate paymentDate = day(v.get("payment_date"));
                for (Map<String, Object> a : allocs) {
                    LocalDate billDate = day(a.get("doc_date"));
                    long days = paymentDate != null && billDate != null ? ChronoUnit.DAYS.between(billDate, paymentDate) : 0;
                    BigDecimal billAmount = a.get("bill_amount") instanceof BigDecimal b ? b : BigDecimal.ZERO;
                    BigDecimal billPaid = a.get("bill_paid") instanceof BigDecimal b ? b : BigDecimal.ZERO;
                    boolean paid = billPaid.compareTo(billAmount) >= 0;
                    PdfPCell c1cell = kit.cell(blank(a.get("doc_no")), false, false, 7f, Color.BLACK, Element.ALIGN_LEFT, c0, 3f);
                    c1cell.setBorder(Rectangle.BOTTOM); c1cell.setBorderColor(A_BORDER);
                    PdfPCell c2cell = kit.cell(money(a.get("amount")), false, false, 8f, Color.BLACK, Element.ALIGN_RIGHT, c1, 3f);
                    c2cell.setBorder(Rectangle.BOTTOM); c2cell.setBorderColor(A_BORDER);
                    PdfPCell c3cell = kit.cell(String.valueOf(days), false, false, 8f, A_GRAY_TXT, Element.ALIGN_CENTER, c2, 3f);
                    c3cell.setBorder(Rectangle.BOTTOM); c3cell.setBorderColor(A_BORDER);
                    Image statusPill = BanglaPdf.pill(writer.getDirectContent(), kit.l(paid ? "Paid" : "Partial"), true, 7.5f,
                        A_GREEN_TXT, A_GREEN_BG, A_GREEN_BORDER, 7f, 2.5f);
                    PdfPCell c4cell = new PdfPCell();
                    c4cell.setBorder(Rectangle.BOTTOM); c4cell.setBorderColor(A_BORDER);
                    c4cell.setPadding(2.5f);
                    c4cell.setHorizontalAlignment(Element.ALIGN_CENTER);
                    c4cell.addElement(new Paragraph(new Chunk(statusPill, 0, 0, true)));
                    billCard.addCell(c1cell); billCard.addCell(c2cell); billCard.addCell(c3cell); billCard.addCell(c4cell);
                }
                if (hasAdvance) {
                    PdfPCell a1 = kit.cell(kit.l("Advance / on account"), false, false, 8f, Color.BLACK, Element.ALIGN_LEFT, c0, 3f);
                    a1.setBorder(Rectangle.BOTTOM); a1.setBorderColor(A_BORDER);
                    PdfPCell a2 = kit.cell(money(advance), false, false, 8f, Color.BLACK, Element.ALIGN_RIGHT, c1, 3f);
                    a2.setBorder(Rectangle.BOTTOM); a2.setBorderColor(A_BORDER);
                    PdfPCell a3 = kit.cell("-", false, false, 8f, A_GRAY_TXT, Element.ALIGN_CENTER, c2, 3f);
                    a3.setBorder(Rectangle.BOTTOM); a3.setBorderColor(A_BORDER);
                    PdfPCell a4 = kit.cell("-", false, false, 8f, A_GRAY_TXT, Element.ALIGN_CENTER, c3, 3f);
                    a4.setBorder(Rectangle.BOTTOM); a4.setBorderColor(A_BORDER);
                    billCard.addCell(a1); billCard.addCell(a2); billCard.addCell(a3); billCard.addCell(a4);
                }
                PdfPCell totLbl = kit.cell(kit.l("Total Applied").toUpperCase(), true, false, 8f, A_NAVY, Element.ALIGN_LEFT, c0, 3f);
                totLbl.setBorder(Rectangle.NO_BORDER);
                PdfPCell totVal = kit.cell(money(allocatedTotal.add(hasAdvance ? advance : BigDecimal.ZERO)), true, false, 8f, A_NAVY, Element.ALIGN_RIGHT, c1, 3f);
                totVal.setBorder(Rectangle.NO_BORDER);
                totVal.setColspan(2);
                PdfPCell totNote = kit.cell(kit.l("All listed bills settled"), false, true, 6.5f, A_GRAY_TXT, Element.ALIGN_RIGHT, c3, 3f);
                totNote.setBorder(Rectangle.NO_BORDER);
                billCard.addCell(totLbl); billCard.addCell(totVal); billCard.addCell(totNote);

                PdfPCell billCardCell = new PdfPCell(billCard);
                billCardCell.setBorder(Rectangle.BOX);
                billCardCell.setBorderColor(A_BORDER);
                billCardCell.setPadding(0f);

                PdfPTable cardsRow = new PdfPTable(new float[]{cardW, gap, billW});
                cardsRow.setTotalWidth(pageW);
                cardsRow.setLockedWidth(true);
                cardsRow.setSpacingBefore(2f);
                PdfPCell padM = new PdfPCell(); padM.setBorder(Rectangle.NO_BORDER);
                cardsRow.addCell(acctCardCell);
                cardsRow.addCell(padM);
                cardsRow.addCell(billCardCell);
                doc.add(cardsRow);
            } else {
                PdfPTable cardsRow = new PdfPTable(new float[]{cardW});
                cardsRow.setTotalWidth(pageW);
                cardsRow.setLockedWidth(true);
                cardsRow.setHorizontalAlignment(Element.ALIGN_CENTER);
                cardsRow.setSpacingBefore(2f);
                cardsRow.addCell(acctCardCell);
                doc.add(cardsRow);
            }

            // ---- footer: Zakat line, tagline, computer-generated note — no signature on this slip ----
            doc.add(line(kit, kit.l("Speak the truth, Establish Namaz (Salah), and pay Zakat."),
                true, false, 8f, Color.BLACK, Element.ALIGN_CENTER, 2f, 1f));
            doc.add(line(kit, kit.l("Mim Enterprise is always with you."),
                true, false, 8.5f, A_GRAY_TXT, Element.ALIGN_CENTER, 0, 1f));
            doc.add(line(kit, kit.l(isReceipt ? "This Money Receipt Is Computer-Generated. Therefore, No Signature Is Required."
                    : "This Payment Voucher Is Computer-Generated. Therefore, No Signature Is Required."),
                false, false, 6.5f, A_GRAY_TXT, Element.ALIGN_CENTER, 0, 0));

            doc.close();
            return out.toByteArray();
        } catch (DocumentException | java.io.IOException e) {
            throw new ApiException("Failed to generate money receipt");
        }
    }

}
