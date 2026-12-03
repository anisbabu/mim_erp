package com.mim.erp.common;

import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.Image;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfBoolean;
import com.lowagie.text.pdf.PdfName;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfWriter;

import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Per-document helper for PDFs that can print in English or Bangla. Text with Bengali characters
 * goes through {@link BanglaPdf} (Java2D shaping); everything else stays in Helvetica, so digits,
 * doc numbers and "MIM ENTERPRISE" look the same in both languages.
 */
public final class PdfKit {
    /** Light slate-blue fill for headers and boxes: little ink, prints clean on any printer. */
    public static final Color TINT = new Color(0xE3, 0xEA, 0xF3);
    /** Dark navy text and rules to go with TINT. */
    public static final Color INK = new Color(0x1F, 0x35, 0x5E);

    private final boolean bn;
    private final PdfWriter writer;
    private final BanglaPdf.Cache cache = new BanglaPdf.Cache();
    private final float pageW;

    public PdfKit(boolean bn, Document doc, PdfWriter writer) {
        this.bn = bn;
        this.writer = writer;
        this.pageW = doc.right() - doc.left();
    }

    private static final float CM = 72f / 2.54f;   // points per centimetre

    /** Inner padding inside the slip margins: 0.5 mm at top, left and right. */
    public static final float SLIP_PAD = 0.05f * CM;
    /** Inner padding above the bottom margin: 1 mm. */
    public static final float SLIP_PAD_BOTTOM = 0.1f * CM;

    /**
     * Blank sales slip (invoice, challan, token) for pre-printed stationery: page 5.5 x 8.5 in,
     * margins top 3.5 cm (letterhead), bottom 2 cm, left and right 0.5 cm, plus padding inside them
     * (0.5 mm top/left/right, 1 mm bottom). Content starts on the padded top edge; the
     * body may run down to the padded bottom edge (no signature block).
     */
    public static Document slip() {
        return new Document(new Rectangle(5.5f * 72f, 8.5f * 72f),
            0.5f * CM + SLIP_PAD, 0.5f * CM + SLIP_PAD, 3.5f * CM + SLIP_PAD, 2f * CM + SLIP_PAD_BOTTOM);
    }

    /**
     * Ask the viewer to print at 100 % ("actual size") and pick paper by the PDF page size. Without it a
     * browser or Acrobat shrinks the page to fit the printer's paper, and every margin comes out wrong.
     */
    public static void printActualSize(PdfWriter writer) {
        writer.addViewerPreference(PdfName.PRINTSCALING, PdfName.NONE);
        writer.addViewerPreference(PdfName.PICKTRAYBYPDFSIZE, PdfBoolean.PDFTRUE);
    }

    /**
     * Slip title as the first line of the page: the tops of its capitals sit on the top margin itself,
     * not one line-spacing lower, so the measured 3.5 cm is where the print starts.
     */
    public Element title(String text, float size, Color color, int align, float before, float after) {
        if (BanglaPdf.hasBengali(text)) return para(text, true, false, size, color, align, before, after);
        Paragraph p = new Paragraph(text, font(true, false, size, color));
        p.setLeading(size * 0.72f);   // Helvetica cap height: baseline sits one cap height below the margin
        p.setAlignment(align);
        p.setSpacingBefore(before);
        p.setSpacingAfter(after + size * 0.3f);
        return p;
    }

    public static boolean isBn(String lang) { return "bn".equalsIgnoreCase(lang); }

    public boolean bn() { return bn; }
    public float pageWidth() { return pageW; }

    /** Printed label: the Bangla one in bn mode, otherwise the English text itself. */
    public String l(String en) {
        return bn && en != null ? BN.getOrDefault(en, en) : en;
    }

    /** Bangla name when printing Bangla and one exists, else the English name. */
    public String name(String nameBn, String name) {
        return bn && nameBn != null && !nameBn.isBlank() ? nameBn : name;
    }

    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    /** Printed date, dd/MM/yyyy; empty when there is none. */
    public static String date(LocalDate d) {
        return d == null ? "" : d.format(DMY);
    }

    /** Quantity with its unit: "30 PCS", or "30 পিস" in Bangla. 1 not 1.00; 2.5 stays. No unit = number only. */
    public String qty(BigDecimal qty, String unit) {
        String n = qty.stripTrailingZeros().toPlainString();
        if (unit == null || unit.isBlank()) return n;
        String u = unit.trim().toUpperCase(Locale.ROOT);
        return n + " " + (bn ? UNIT_BN.getOrDefault(u, u) : u);
    }

    /** The unit every listed product shares, or null when they differ (a total across units has no unit). */
    public static String sharedUnit(Collection<UUID> productIds, Map<UUID, String> units) {
        Set<String> seen = new HashSet<>();
        for (UUID id : productIds) {
            String u = units.get(id);
            seen.add(u == null ? "" : u.trim().toUpperCase(Locale.ROOT));
        }
        return seen.size() == 1 ? seen.iterator().next() : null;
    }

    private static final Map<String, String> UNIT_BN = Map.ofEntries(
        Map.entry("PCS", "পিস"), Map.entry("PC", "পিস"),
        Map.entry("FT", "ফুট"), Map.entry("SFT", "বর্গফুট"),
        Map.entry("INCH", "ইঞ্চি"), Map.entry("IN", "ইঞ্চি"),
        Map.entry("MTR", "মিটার"), Map.entry("M", "মিটার"),
        Map.entry("KG", "কেজি"), Map.entry("GM", "গ্রাম"), Map.entry("LTR", "লিটার"),
        Map.entry("BOX", "বক্স"), Map.entry("PAC", "প্যাকেট"), Map.entry("PKT", "প্যাকেট"),
        Map.entry("ROLL", "রোল"), Map.entry("SET", "সেট"), Map.entry("PAIR", "জোড়া"),
        Map.entry("DOZ", "ডজন"), Map.entry("BAG", "ব্যাগ"), Map.entry("SHEET", "শিট")
    );

    /** Column widths in points for a table spanning the page, from relative widths. */
    public float[] cols(float... ratios) {
        float sum = 0;
        for (float r : ratios) sum += r;
        float[] w = new float[ratios.length];
        for (int i = 0; i < w.length; i++) w[i] = pageW * ratios[i] / sum;
        return w;
    }

    private static Font font(boolean bold, boolean italic, float size, Color color) {
        String f = bold ? FontFactory.HELVETICA_BOLD : italic ? FontFactory.HELVETICA_OBLIQUE : FontFactory.HELVETICA;
        return FontFactory.getFont(f, size, Font.NORMAL, color);
    }

    /** Table cell with uniform padding; colWidth is the full column width in points. */
    public PdfPCell cell(String text, boolean bold, boolean italic, float size, Color color, int align,
                         float colWidth, float pad) {
        PdfPCell c;
        if (BanglaPdf.hasBengali(text)) {
            c = BanglaPdf.cell(writer.getDirectContent(), cache, text, bold, size, color, align, colWidth, pad, pad);
        } else {
            c = new PdfPCell(new Phrase(text != null ? text : "", font(bold, italic, size, color)));
            c.setHorizontalAlignment(align);
            c.setPadding(pad);
        }
        c.setVerticalAlignment(Element.ALIGN_MIDDLE);   // text sits mid-height in every cell and coloured box
        return c;
    }

    public PdfPCell cell(String text, boolean bold, float size, Color color, int align, float colWidth, float pad) {
        return cell(text, bold, false, size, color, align, colWidth, pad);
    }

    /** Full-width block (title, footer, note) with spacing; centered or left. */
    public Element para(String text, boolean bold, boolean italic, float size, Color color, int align,
                        float before, float after) {
        if (BanglaPdf.hasBengali(text)) {
            Image img = BanglaPdf.text(writer.getDirectContent(), cache, text, bold, size, color, align, pageW);
            img.setSpacingBefore(before);
            img.setSpacingAfter(after);
            return img;
        }
        Paragraph p = new Paragraph(text, font(bold, italic, size, color));
        p.setAlignment(align);
        p.setSpacingBefore(before);
        p.setSpacingAfter(after);
        return p;
    }

    private static final Map<String, String> BN = Map.ofEntries(
        Map.entry("SALES INVOICE", "বিক্রয় ইনভয়েস"),
        Map.entry("Previous Balance", "পূর্বের বাকি"),
        Map.entry("Advance Balance", "অগ্রিম জমা"),
        Map.entry("Salesperson", "বিক্রয়কর্মী"),
        Map.entry("This Invoice (On Credit)", "এই ইনভয়েস (বাকিতে)"),
        Map.entry("Paid In Cash", "নগদ পরিশোধ"),
        Map.entry("Balance Due", "মোট বাকি"),
        Map.entry("Transport & lifting", "পরিবহন ও উঠানামা"),
        Map.entry("DELIVERY CHALLAN", "ডেলিভারি চালান"),
        Map.entry("TOKEN", "টোকেন"),
        Map.entry("CHEQUE RECEIPT", "চেক প্রাপ্তি রসিদ"),
        Map.entry("Invoice No", "ইনভয়েস নং"),
        Map.entry("Order No", "অর্ডার নং"),
        Map.entry("Challan No", "চালান নং"),
        Map.entry("Against Ref", "সূত্র"),
        Map.entry("Date", "তারিখ"),
        Map.entry("Payment", "পেমেন্ট"),
        Map.entry("CASH", "নগদ"),
        Map.entry("CREDIT", "বাকি"),
        Map.entry("Customer", "গ্রাহক"),
        Map.entry("Contact", "যোগাযোগ"),
        Map.entry("Discount by", "ছাড় অনুমোদন"),
        Map.entry("Deliver to", "ডেলিভারির ঠিকানা"),
        Map.entry("Warehouse", "গুদাম"),
        Map.entry("WAREHOUSE", "গুদাম"),
        Map.entry("Status", "অবস্থা"),
        Map.entry("ISSUED", "ইস্যুকৃত"),
        Map.entry("CONSOLIDATED", "একত্রীকৃত"),
        Map.entry("CANCELLED", "বাতিল"),
        Map.entry("Product", "পণ্য"),
        Map.entry("Qty", "পরিমাণ"),
        Map.entry("Unit Price", "একক দাম"),
        Map.entry("Gross Total", "মোট (ছাড়ের আগে)"),
        Map.entry("Discount", "ছাড়"),
        Map.entry("Net Total", "নিট মোট"),
        Map.entry("TOTAL", "সর্বমোট"),
        Map.entry("TOTAL ITEMS", "মোট পণ্য"),
        Map.entry("Thank you for your business with us.", "আমাদের সাথে ব্যবসা করার জন্য আপনাকে আন্তরিক ধন্যবাদ।"),
        Map.entry("Received by", "গ্রহণকারী"),
        Map.entry("Seller's Signature", "বিক্রেতার স্বাক্ষর"),
        Map.entry("Customer Signature", "গ্রাহকের স্বাক্ষর"),
        Map.entry("Dispatched by", "প্রেরক"),
        Map.entry("Received on", "গ্রহণের তারিখ"),
        Map.entry("Mobile", "মোবাইল"),
        Map.entry("Cheque no.", "চেক নং"),
        Map.entry("Bank", "ব্যাংক"),
        Map.entry("Branch", "শাখা"),
        Map.entry("Branch Name", "শাখার নাম"),
        Map.entry("Address", "ঠিকানা"),
        Map.entry("Maturity date", "পাকার তারিখ"),
        Map.entry("Amount", "টাকার পরিমাণ"),
        Map.entry("In words", "কথায়"),
        Map.entry("Inword", "কথায়"),
        Map.entry("Note", "মন্তব্য"),
        Map.entry("Customer signature", "গ্রাহকের স্বাক্ষর"),
        Map.entry("Tk", "টাকা"),
        Map.entry("This receipt acknowledges the cheque only. Payment is credited to the customer's account once the cheque is honoured by the bank.",
            "এই রসিদ শুধু চেক গ্রহণের স্বীকৃতি। ব্যাংক চেক পরিশোধ করলে তবেই টাকা গ্রাহকের হিসাবে জমা হবে।"),
        Map.entry("dispatch note", "এই টোকেন শুধু %s থেকে মাল ছাড়ের অনুমতি দেয়। টোকেন ছাড়া মাল ছাড়বেন না।"),
        // receipt / payment voucher
        Map.entry("RECEIPT VOUCHER", "প্রাপ্তি ভাউচার"),
        Map.entry("PAYMENT VOUCHER", "পরিশোধ ভাউচার"),
        Map.entry("Voucher no.", "ভাউচার নং"),
        Map.entry("Received from", "যার নিকট থেকে প্রাপ্ত"),
        Map.entry("Paid to", "যাকে পরিশোধ"),
        Map.entry("Mode", "মাধ্যম"),
        Map.entry("Cash", "নগদ"),
        Map.entry("Reference", "রেফারেন্স"),
        Map.entry("Discount allowed", "প্রদত্ত বাট্টা"),
        Map.entry("Discount received", "প্রাপ্ত বাট্টা"),
        Map.entry("AIT deducted by customer", "গ্রাহক কর্তৃক কর্তিত অগ্রিম আয়কর"),
        Map.entry("AIT deducted at source", "উৎসে কর্তিত অগ্রিম আয়কর"),
        Map.entry("DEBIT NOTE", "ডেবিট নোট"),
        Map.entry("PURCHASE RETURN", "ক্রয় ফেরত"),
        Map.entry("Debit note no.", "ডেবিট নোট নং"),
        Map.entry("Return no.", "ফেরত নং"),
        Map.entry("Supplier", "সরবরাহকারী"),
        Map.entry("Against bill", "বিলের বিপরীতে"),
        Map.entry("Reason", "কারণ"),
        Map.entry("Settlement", "নিষ্পত্তি"),
        Map.entry("Adjusted against the supplier's account", "সরবরাহকারীর হিসাবে সমন্বয়"),
        Map.entry("Refund received in", "ফেরত টাকা জমা"),
        Map.entry("Goods returned", "ফেরত পণ্য"),
        Map.entry("Input VAT reversed", "ইনপুট ভ্যাট বাদ"),
        Map.entry("Supplier's acknowledgement", "সরবরাহকারীর স্বীকৃতি"),
        Map.entry("CONTRA VOUCHER", "কন্ট্রা ভাউচার"),
        Map.entry("Paid out of (Cr)", "যেখান থেকে (ক্রেডিট)"),
        Map.entry("Paid into (Dr)", "যেখানে জমা (ডেবিট)"),
        Map.entry("Entered by", "লিখেছেন"),
        Map.entry("Approved by", "অনুমোদনকারী"),
        Map.entry("Prepared by", "প্রস্তুতকারী"),
        Map.entry("VAT deducted by customer", "গ্রাহক কর্তৃক কর্তিত ভ্যাট"),
        Map.entry("VAT deducted at source", "উৎসে কর্তিত ভ্যাট"),
        Map.entry("Against bills", "যে বিলের বিপরীতে"),
        Map.entry("Bill no.", "বিল নং"),
        Map.entry("Bill date", "বিলের তারিখ"),
        Map.entry("Bill amount", "বিলের টাকা"),
        Map.entry("Settled", "সমন্বয়"),
        Map.entry("Advance / on account", "অগ্রিম / হিসাবে জমা"),
        Map.entry("Balance due after this receipt", "এই প্রাপ্তির পর বাকি"),
        Map.entry("Balance payable after this payment", "এই পরিশোধের পর দেনা"),
        Map.entry("Advance held", "অগ্রিম জমা আছে"),
        Map.entry("Receiver's signature", "গ্রহীতার স্বাক্ষর"),
        Map.entry("Authorised by", "অনুমোদনকারী"),
        // money receipt (customer cash/cheque receipt slip)
        Map.entry("MR No.", "এম আর নং"),
        Map.entry("MR Date", "এম আর তারিখ"),
        Map.entry("Money Receipt", "মানি রিসিট"),
        Map.entry("Tel", "টেল"),
        Map.entry("Received with thanks from", "যার নিকট থেকে ধন্যবাদসহ গৃহীত"),
        Map.entry("Taka", "টাকা"),
        Map.entry("Taka (In Word)", "কথায় টাকা"),
        Map.entry("by Cash/Cheque", "নগদ/চেক দ্বারা"),
        Map.entry("Cheque", "চেক"),
        Map.entry("Bank Transfer", "ব্যাংক ট্রান্সফার"),
        Map.entry("Dated", "তারিখ"),
        Map.entry("Drawn On", "যে ব্যাংকের উপর"),
        Map.entry("Narration", "বিবরণ"),
        Map.entry("Authorized Signature", "অনুমোদিত স্বাক্ষর")
    );
}
