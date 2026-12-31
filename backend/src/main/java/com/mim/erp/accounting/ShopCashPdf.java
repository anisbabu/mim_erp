package com.mim.erp.accounting;

import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import com.mim.erp.common.ApiException;
import com.mim.erp.common.PdfKit;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static com.mim.erp.common.SlipParts.*;

/** Slips that prove what a shop did with its cash: an expense, and products bought from an outside shop. */
final class ShopCashPdf {

    private ShopCashPdf() {}

    private interface Body { void write(Document doc, PdfKit kit) throws DocumentException; }

    private static byte[] slip(boolean bn, Body body) {
        try {
            Document doc = PdfKit.slip();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfWriter writer = PdfWriter.getInstance(doc, out);
            doc.open();
            body.write(doc, new PdfKit(bn, doc, writer));
            doc.close();
            return PdfKit.onLetter(out.toByteArray());
        } catch (DocumentException e) {
            throw new ApiException("Could not create the PDF: " + e.getMessage());
        }
    }

    private static String words(BigDecimal amount, boolean bn) {
        return bn ? ChequeReceiptPdf.banglaWords(amount) : "Taka " + ChequeReceiptPdf.words(amount) + " only";
    }

    private static PdfPTable signs(PdfKit kit, String first) throws DocumentException {
        PdfPTable t = signatures(kit, first, "Prepared by", "Authorised by");
        t.setKeepTogether(true);
        return t;
    }

    static byte[] expense(Map<String, Object> v, boolean bn) {
        return slip(bn, (doc, kit) -> {
            boolean cancelled = "CANCELLED".equals(v.get("status"));
            doc.add(kit.title(kit.l("EXPENSE VOUCHER") + (cancelled ? " - " + kit.l("CANCELLED") : ""), 13, Color.BLACK, Element.ALIGN_CENTER, 0, 6));
            BigDecimal amount = (BigDecimal) v.get("amount");
            doc.add(keyValues(kit, new String[][]{
                {"Voucher no.", (String) v.get("voucher_no")},
                {"Date", PdfKit.date(day(v.get("voucher_date")))},
                {"Shop", kit.name((String) v.get("shop_bn"), (String) v.get("shop"))},
                {"Spent on", kit.name((String) v.get("expense_bn"), (String) v.get("expense"))},
                {"Amount", kit.l("Tk") + " " + money(amount)},
                {"In words", words(amount, bn)},
                {"Paid from", kit.l("Shop cash")},
                {"Note", (String) v.get("description")},
                {"Cancel reason", cancelled ? (String) v.get("cancel_reason") : null},
                {"Entered by", (String) v.get("entered_by")},
            }));
            doc.add(signs(kit, "Received by"));
        });
    }

    static byte[] purchase(Map<String, Object> v, List<Map<String, Object>> lines, boolean bn) {
        return slip(bn, (doc, kit) -> {
            doc.add(kit.title(kit.l("PURCHASE VOUCHER"), 13, Color.BLACK, Element.ALIGN_CENTER, 0, 6));
            BigDecimal total = (BigDecimal) v.get("total"), due = (BigDecimal) v.get("due");
            doc.add(keyValues(kit, new String[][]{
                {"Purchase no.", PdfKit.docNo((String) v.get("po_no"))},
                {"Memo no.", (String) v.get("memo")},
                {"Date", PdfKit.date(day(v.get("order_date")))},
                {"Shop", kit.name((String) v.get("shop_bn"), (String) v.get("shop"))},
                {"Bought from", kit.name((String) v.get("supplier_bn"), (String) v.get("supplier"))},
                {"Mobile", (String) v.get("supplier_mobile")},
                {"Entered by", (String) v.get("entered_by")},
            }));
            PdfPTable goods = items(kit, new float[]{0.4f, 3f, 1f, 1.1f, 1.3f}, new String[]{"#", "Product", "Qty", "Rate", "Amount"}, 2,
                java.util.stream.IntStream.range(0, lines.size()).mapToObj(i -> {
                    Map<String, Object> l = lines.get(i);
                    BigDecimal qty = (BigDecimal) l.get("qty"), price = (BigDecimal) l.get("unit_price");
                    return new String[]{String.valueOf(i + 1), kit.name((String) l.get("name_bn"), (String) l.get("name")),
                        kit.qty(qty, (String) l.get("unit")), money(price), money(qty.multiply(price))};
                }).toList(), new String[]{"TOTAL", money(total)});
            goods.setSpacingBefore(8);
            goods.setHeaderRows(1);
            doc.add(goods);
            PdfPTable sums = keyValues(kit, new String[][]{
                {"In words", words(total, bn)},
                {"Paid", kit.l("Tk") + " " + money(total.subtract(due))},
                {"Payment voucher no.", (String) v.get("vouchers")},
                {"Due", due.signum() > 0 ? kit.l("Tk") + " " + money(due) : null},
            });
            sums.setSpacingBefore(8);
            doc.add(sums);
            doc.add(signs(kit, "Seller's Signature"));
        });
    }
}
