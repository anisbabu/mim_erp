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

    private static String money(Object o) {
        BigDecimal b = o == null ? BigDecimal.ZERO : o instanceof BigDecimal d ? d : new BigDecimal(o.toString());
        return String.format("%,.2f", b.setScale(2, RoundingMode.HALF_UP));
    }

    private static LocalDate day(Object o) {
        return o instanceof java.sql.Date d ? d.toLocalDate() : o instanceof LocalDate l ? l : null;
    }

    /** Capitalises the first letter of every word, e.g. "...and five paisa only" -> "...And Five Paisa Only". */
    private static String initCaps(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        boolean newWord = true;
        for (char c : s.toCharArray()) {
            if (Character.isLetter(c) && newWord) { sb.append(Character.toUpperCase(c)); newWord = false; }
            else { sb.append(c); if (!Character.isLetter(c)) newWord = true; }
        }
        return sb.toString();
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
            doc.add(line(kit, kit.l("Bismillahir Rahmanir Rahim"), true, true, 9f, GREEN, Element.ALIGN_CENTER, 0, 3));
            doc.add(line(kit, "MIM ENTERPRISE", true, false, 15, Color.BLACK, Element.ALIGN_CENTER, 0, 3));
            doc.add(line(kit, kit.l("Mim Enterprise is always with you."), true, true, 9f, Color.DARK_GRAY, Element.ALIGN_CENTER, 0, 1));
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
            List<BanglaPdf.Run> fromRuns = bn
                ? List.of(
                    new BanglaPdf.Run(fromLabel + " ", true),
                    new BanglaPdf.Run(money(v.get("amount")) + " ", true),
                    new BanglaPdf.Run(kit.l("Taka").toUpperCase() + ", ", true),
                    new BanglaPdf.Run(partyName.toUpperCase() + " ", true),
                    new BanglaPdf.Run(isReceipt ? "থেকে পেয়ে।" : "কে প্রদান করা হলো।", false))
                : List.of(
                    new BanglaPdf.Run(fromLabel + " ", true),
                    new BanglaPdf.Run(money(v.get("amount")) + " ", true),
                    new BanglaPdf.Run(kit.l("Taka").toUpperCase() + " ", true),
                    new BanglaPdf.Run(kit.l(isReceipt ? "from" : "to").toUpperCase() + " ", false),
                    new BanglaPdf.Run(partyName.toUpperCase(), true));
            Image fromImg = BanglaPdf.mixedLine(writer.getDirectContent(), new BanglaPdf.Cache(), fromRuns, 9.5f, Color.BLACK);
            // a long party name can make this line wider than the slip — shrink it to fit rather than
            // spill past the border
            if (fromImg.getScaledWidth() > kit.pageWidth())
                fromImg.scaleToFit(kit.pageWidth(), fromImg.getScaledHeight());
            fromImg.setAlignment(Element.ALIGN_CENTER);
            fromImg.setSpacingBefore(1.5f);
            fromImg.setSpacingAfter(1.5f);
            doc.add(fromImg);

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
            if (!allocs.isEmpty()) {
                LocalDate paymentDate = day(v.get("payment_date"));
                String[] billHead = {"Bill No", "Amount", "Days"};
                float billNoW = textW(kit.l(billHead[0]), true, 8.5f);
                float billAmtW = textW(kit.l(billHead[1]), true, 8.5f);
                float billDaysW = textW(kit.l(billHead[2]), true, 8.5f);
                for (Map<String, Object> a : allocs) {
                    billNoW = Math.max(billNoW, textW(blank(a.get("doc_no")), false, 9f));
                    billAmtW = Math.max(billAmtW, textW(money(a.get("amount")), false, 9f));
                }
                billNoW += 2 * 2.5f + 4f;
                billAmtW += 2 * 2.5f + 4f;
                billDaysW += 2 * 2.5f + 4f;
                billTblW = billNoW + billAmtW + billDaysW;
                float[] billW = {billNoW, billAmtW, billDaysW};
                billTbl = new PdfPTable(billW);
                billTbl.setTotalWidth(billTblW);
                billTbl.setLockedWidth(true);
                for (int i = 0; i < billHead.length; i++) {
                    int hAlign = i == 0 ? Element.ALIGN_LEFT : i == 2 ? Element.ALIGN_CENTER : Element.ALIGN_RIGHT;
                    PdfPCell h = kit.cell(kit.l(billHead[i]), true, 8.5f, Color.BLACK, hAlign, billW[i], 2.5f);
                    h.setBackgroundColor(PdfKit.TINT);
                    h.setBorderColor(Color.GRAY);
                    billTbl.addCell(h);
                }
                for (Map<String, Object> a : allocs) {
                    LocalDate billDate = day(a.get("doc_date"));
                    long days = paymentDate != null && billDate != null ? ChronoUnit.DAYS.between(billDate, paymentDate) : 0;
                    PdfPCell c1 = kit.cell(blank(a.get("doc_no")), false, 9f, Color.BLACK, Element.ALIGN_LEFT, billW[0], 2.5f);
                    c1.setBorderColor(Color.LIGHT_GRAY);
                    PdfPCell c2 = kit.cell(money(a.get("amount")), false, 9f, Color.BLACK, Element.ALIGN_RIGHT, billW[1], 2.5f);
                    c2.setBorderColor(Color.LIGHT_GRAY);
                    PdfPCell c3 = kit.cell(String.valueOf(days), false, 9f, Color.BLACK, Element.ALIGN_CENTER, billW[2], 2.5f);
                    c3.setBorderColor(Color.LIGHT_GRAY);
                    billTbl.addCell(c1); billTbl.addCell(c2); billTbl.addCell(c3);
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
            acct.setHorizontalAlignment(billTbl != null ? Element.ALIGN_RIGHT : Element.ALIGN_CENTER);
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

            // ---- bill table (left) and balance table (right) side by side when there's a bill table,
            // else the balance table alone, centered — no signature is collected on this slip ----
            if (billTbl != null) {
                float sidePad = 6f;
                PdfPTable sideBySide = new PdfPTable(new float[]{sidePad, billTblW, kit.pageWidth() - billTblW - 2 * sidePad, sidePad});
                sideBySide.setTotalWidth(kit.pageWidth());
                sideBySide.setLockedWidth(true);
                sideBySide.setSpacingBefore(2f);
                PdfPCell padL = new PdfPCell(); padL.setBorder(Rectangle.NO_BORDER);
                PdfPCell billCell = new PdfPCell(billTbl);
                billCell.setBorder(Rectangle.NO_BORDER);
                billCell.setPadding(0f);
                PdfPCell acctCell = new PdfPCell(acct);
                acctCell.setBorder(Rectangle.NO_BORDER);
                acctCell.setPadding(0f);
                PdfPCell padR = new PdfPCell(); padR.setBorder(Rectangle.NO_BORDER);
                sideBySide.addCell(padL);
                sideBySide.addCell(billCell);
                sideBySide.addCell(acctCell);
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
                kit.l("Speak the truth, Establish Namaz (Salah), and pay Zakat.")
            };
            Image[] footerImgs = new Image[footerLines.length];
            for (int i = 0; i < footerLines.length; i++) {
                footerImgs[i] = kit.paraAt(footerLines[i], true, 8f, Color.BLACK, Element.ALIGN_CENTER, MARGIN, 0);
            }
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

}
