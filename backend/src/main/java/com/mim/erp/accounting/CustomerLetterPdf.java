package com.mim.erp.accounting;

import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Image;
import com.lowagie.text.PageSize;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfGState;
import com.lowagie.text.pdf.PdfTemplate;
import com.lowagie.text.pdf.PdfWriter;
import com.mim.erp.common.ApiException;
import com.mim.erp.common.BanglaPdf;
import com.mim.erp.common.PdfKit;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The owner's New Year letter, one A4 page per customer, always in Bangla: it thanks the customer for clearing all
 * dues, or states the amount still due and asks for it.
 * Beside the signature a small table gives the total bought and the total paid up to the same date.
 * With the letterhead it prints complete on plain paper; without it the top is left blank for the printed pad.
 * The signature is never printed: the space above the name is for signing by hand.
 */
final class CustomerLetterPdf {

    private static final float W = PageSize.A4.getWidth(), H = PageSize.A4.getHeight(), LEFT = 62, WIDTH = W - 2 * LEFT;
    private static final float SIZE = 12f, LINE = 20f;
    private static final Color NAVY = new Color(0x2B, 0x2A, 0x6B);

    /** due = null: all dues are cleared. summary = null: no transactions, so no table. */
    record Letter(String name, BigDecimal due, Summary summary) {}

    /** From the day the books start: bought is net of returns; closing is the ledger balance, checked but not printed. */
    record Summary(LocalDate from, BigDecimal bought, BigDecimal paid, BigDecimal closing) {}

    private final PdfContentByte cb;
    private final BanglaPdf.Cache cache = new BanglaPdf.Cache();
    private final Map<String, PdfTemplate> paragraphs = new HashMap<>();   // the same on every page: drawn once
    private Image logo;

    private CustomerLetterPdf(PdfContentByte cb) { this.cb = cb; }

    static byte[] render(List<Letter> letters, LocalDate letterDate, LocalDate paidUpTo, boolean letterhead) {
        try {
            Document doc = new Document(PageSize.A4, 0, 0, 0, 0);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfWriter writer = PdfWriter.getInstance(doc, out);
            doc.open();
            PdfKit.printActualSize(writer);
            CustomerLetterPdf p = new CustomerLetterPdf(writer.getDirectContent());
            for (int i = 0; i < letters.size(); i++) {
                if (i > 0) doc.newPage();
                p.page(letters.get(i), bnDate(letterDate), bnDate(paidUpTo), letterhead);
                writer.setPageEmpty(false);
            }
            doc.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new ApiException("Could not create the PDF: " + e.getMessage());
        }
    }

    /** y values are measured down from the top edge. */
    private void page(Letter letter, String date, String upTo, boolean letterhead) throws Exception {
        String name = letter.name();
        if (letterhead) letterhead();
        String bismillah = "বিসমিল্লাহির রহমানির রহিম।";
        float bw = BanglaPdf.width(bismillah, true, SIZE);
        text(bismillah, true, SIZE, (W - bw) / 2, 150, bw + 40);
        rule((W - bw) / 2, (W + bw) / 2, 168, 0.7f);
        String dated = "তারিখঃ " + date;
        float dw = BanglaPdf.width(dated, false, SIZE);
        text(dated, false, SIZE, LEFT + WIDTH - dw, 178, dw + 40);

        // one line of text, so both parts have the same size and a single space; smaller only when too long
        String to = "মেসার্স " + name.strip();
        float size = SIZE;
        while (size > 8 && BanglaPdf.width(to, true, size) > WIDTH) size -= 0.5f;
        text(to, true, size, LEFT, 206, WIDTH + 40);

        float y = 246;
        text("সম্মানিত ব্যবসায়িক অংশীদার,", true, SIZE, LEFT, y, WIDTH);
        text("আসসালামু আলাইকুম।", true, SIZE, LEFT, y += 26, WIDTH);
        y += 24;
        for (String s : List.of(
                "মিম এন্টারপ্রাইজ এর পক্ষ থেকে আপনাকে নতুন বছরের অগ্রিম শুভেচ্ছা ও অভিনন্দন। আমরা একে অপরের ব্যবসায়িক অংশীদার হতে পেরে সত্যিই আনন্দিত ও গর্বিত।",
                letter.due() != null ? due(letter.due(), upTo) : "আপনাকে এই মর্মে নিশ্চিত করা যাচ্ছে যে, আপনি " + upTo + " তারিখ পর্যন্ত মিম এন্টারপ্রাইজের পূর্বের সকল বকেয়া পাওনা টাকা পরিশোধ করেছেন। "
                    + "আমাদের প্রতিষ্ঠানের সাথে সুষ্ঠুভাবে ব্যবসা পরিচালনা ও সময়মত পূর্বের সকল বকেয়া পাওনা টাকা পরিশোধ করার জন্য আপনাকে মিম এন্টারপ্রাইজের পক্ষ থেকে আন্তরিক ধন্যবাদ ও কৃতজ্ঞতা জানাচ্ছি।",
                "মিম এন্টারপ্রাইজ নতুন বছরেও পূর্বের বছরের ন্যায় আপনার সহযোগিতা এবং সমর্থন আশা করে। নতুন বছরেও আমরা একে অপরের ব্যবসায়িক অংশীদার হতে পারা সত্যিই এক অসাধারণ মাইল ফলক হয়ে থাকবে।"))
            y += justified(s, y) + 8;
        y += 22;
        text("আপনার সার্বিক সাফল্য ও মঙ্গল কামনায়।", true, SIZE, LEFT, y, WIDTH);
        if (letter.summary() != null) summary(letter.summary(), upTo, y + 30);
        y += 78;   // room to sign
        text("আশিক মাহমুদ ফারুক", true, SIZE, LEFT, y, WIDTH);
        y += 21;
        for (String s : List.of("স্বত্বাধিকারী", "মিম এন্টারপ্রাইজ, কারওয়ান বাজার,", "ঢাকা।")) {
            text(s, false, SIZE, LEFT, y, WIDTH);
            y += 21;
        }
        centered("সদা সত্য কথা বলুন, নামাজ কায়েম ও যাকাত আদায় করুন।", 742);
        centered("মিম এন্টারপ্রাইজ সর্বদা আপনার সাথে আছে।", 768);
    }

    /** Total bought and total paid side by side, at the right of the signature, under a heading with the period. */
    private void summary(Summary s, String upTo, float top) throws Exception {
        float w = 270, half = w / 2, x = LEFT + WIDTH - w, head = 40, h = 88;
        cb.saveState();
        cb.setColorFill(new Color(0xEC, 0xEE, 0xF6));
        cb.rectangle(x, H - top - head, w, head);
        cb.fill();
        cb.setColorStroke(NAVY);
        cb.setLineWidth(0.8f);
        cb.rectangle(x, H - top - h, w, h);
        cb.moveTo(x, H - top - head); cb.lineTo(x + w, H - top - head);
        cb.moveTo(x + half, H - top - head); cb.lineTo(x + half, H - top - h);
        cb.stroke();
        cb.restoreState();
        centeredIn("লেনদেনের সারসংক্ষেপ", true, 11.5f, x, w, top + 3);
        centeredIn(bnDate(s.from()) + " থেকে " + upTo + " পর্যন্ত", false, 9.5f, x, w, top + 21);
        centeredIn("মোট ক্রয় (টাকা)", false, 10.5f, x, half, top + head + 5);
        centeredIn(bnDigits(money(s.bought())), true, 12.5f, x, half, top + head + 24);
        centeredIn("মোট পরিশোধ (টাকা)", false, 10.5f, x + half, half, top + head + 5);
        centeredIn(bnDigits(money(s.paid())), true, 12.5f, x + half, half, top + head + 24);
    }

    private void centeredIn(String s, boolean bold, float size, float x, float w, float top) throws Exception {
        text(s, bold, size, x + (w - BanglaPdf.width(s, bold, size)) / 2, top, w + 40);
    }

    private static String due(BigDecimal amount, String upTo) {
        return "আমাদের হিসাব অনুযায়ী " + upTo + " তারিখ পর্যন্ত আপনার নিকট মিম এন্টারপ্রাইজের মোট বকেয়া পাওনা " + bnDigits(money(amount))
            + " টাকা (কথায়: " + ChequeReceiptPdf.banglaWords(amount) + ")। উক্ত বকেয়া টাকা যত দ্রুত সম্ভব পরিশোধ করার জন্য আপনাকে বিনীত অনুরোধ জানাচ্ছি। "
            + "হিসাবে কোনো গরমিল মনে হলে অনুগ্রহ করে আমাদের সাথে যোগাযোগ করুন।";
    }

    /** 30,26,934.06: commas by lakh and crore, to agree with the words (NumberFormat only groups by thousand). */
    private static String money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP).toPlainString().replaceAll("(?<=\\d)(?=(\\d\\d)*\\d{3}\\.)", ",");
    }

    private void letterhead() throws Exception {
        if (logo == null) try (InputStream in = CustomerLetterPdf.class.getResourceAsStream("/pdf/me-logo.jpg")) {
            logo = Image.getInstance(in.readAllBytes());
        }
        // pale logo behind the text
        cb.saveState();
        PdfGState pale = new PdfGState();
        pale.setFillOpacity(0.07f);
        cb.setGState(pale);
        cb.addImage(logo, 330, 0, 0, 330, (W - 330) / 2, H - 640);
        cb.restoreState();

        cb.addImage(logo, 78, 0, 0, 78, 36, H - 104);
        BaseFont serif = BaseFont.createFont(BaseFont.TIMES_BOLD, BaseFont.WINANSI, false);
        float x = 128, room = W - 36 - x;
        cb.saveState();
        cb.setColorFill(NAVY);
        cb.setColorStroke(NAVY);
        latin(serif, "MIM ENTERPRISE", 40, x, 56, room);
        latin(serif, "Shop# 1: 09/110, 1No City Corporation Market, Kawran Bazar, Dhaka-1215.", 10, x, 73, room);
        latin(serif, "Shop# 2: 35/2/3, Kazi Nazrul Avenue, Karwan Bazar Metro Rail Station, Dhaka-1215", 10, x, 86, room);
        latin(serif, "Phone: 01716-630952, 01919-630952, 01332-553753, 01332-553754, 01332-553755", 10, x, 99, room);
        cb.setLineWidth(1.6f);
        cb.moveTo(0, H - 114); cb.lineTo(W, H - 114); cb.stroke();
        cb.setLineWidth(0.7f);
        cb.moveTo(0, H - 118); cb.lineTo(W, H - 118); cb.stroke();
        cb.restoreState();
    }

    /** Latin text on a baseline, made smaller if it would run past the room it has. */
    private void latin(BaseFont f, String s, float size, float x, float y, float room) {
        float w = f.getWidthPoint(s, size);
        cb.beginText();
        cb.setFontAndSize(f, w > room ? size * room / w : size);
        cb.showTextAligned(Element.ALIGN_LEFT, s, x, H - y, 0);
        cb.endText();
    }

    private void text(String s, boolean bold, float size, float x, float top, float width) throws Exception {
        Image img = BanglaPdf.text(cb, cache, s, bold, size, Color.BLACK, Element.ALIGN_LEFT, width);
        img.setAbsolutePosition(x, H - top - img.getHeight());
        cb.addImage(img);
    }

    private void centered(String s, float top) throws Exception {
        float w = BanglaPdf.width(s, true, SIZE + 1);
        text(s, true, SIZE + 1, (W - w) / 2, top, w + 40);
    }

    private void rule(float x1, float x2, float y, float weight) {
        cb.saveState();
        cb.setLineWidth(weight);
        cb.moveTo(x1, H - y); cb.lineTo(x2, H - y); cb.stroke();
        cb.restoreState();
    }

    /** Paragraph with both edges straight, except its last line. Returns its height. */
    private float justified(String s, float top) throws Exception {
        PdfTemplate t = paragraphs.get(s);
        if (t == null) {
            float space = BanglaPdf.width("ক ক", false, SIZE) - 2 * BanglaPdf.width("ক", false, SIZE);
            List<List<String>> lines = new ArrayList<>(List.of(new ArrayList<>()));
            float used = 0;
            for (String word : s.split(" ")) {
                float w = BanglaPdf.width(word, false, SIZE);
                List<String> line = lines.get(lines.size() - 1);
                if (!line.isEmpty() && used + space + w > WIDTH) { lines.add(line = new ArrayList<>()); used = 0; }
                used += (line.isEmpty() ? 0 : space) + w;
                line.add(word);
            }
            float h = lines.size() * LINE;
            t = cb.createTemplate(WIDTH, h);
            for (int i = 0; i < lines.size(); i++) {
                List<String> line = lines.get(i);
                float words = 0, x = 0;
                for (String w : line) words += BanglaPdf.width(w, false, SIZE);
                float gap = i == lines.size() - 1 || line.size() == 1 ? space : (WIDTH - words) / (line.size() - 1);
                for (String w : line) {
                    float ww = BanglaPdf.width(w, false, SIZE);
                    Image img = BanglaPdf.text(cb, cache, w, false, SIZE, Color.BLACK, Element.ALIGN_LEFT, ww + 40);
                    img.setAbsolutePosition(x, h - i * LINE - img.getHeight());
                    t.addImage(img);
                    x += ww + gap;
                }
            }
            paragraphs.put(s, t);
        }
        cb.addTemplate(t, LEFT, H - top - t.getHeight());
        return t.getHeight();
    }

    private static String bnDate(LocalDate d) { return bnDigits(PdfKit.date(d)); }

    private static String bnDigits(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) b.append(c >= '0' && c <= '9' ? (char) ('০' + c - '0') : c);
        return b.toString();
    }
}
