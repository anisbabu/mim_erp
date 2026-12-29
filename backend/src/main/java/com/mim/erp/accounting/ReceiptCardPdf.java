package com.mim.erp.accounting;

import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfTemplate;
import com.lowagie.text.pdf.PdfWriter;
import com.mim.erp.common.ApiException;
import com.mim.erp.common.BanglaPdf;
import com.mim.erp.common.PdfKit;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.GeneralPath;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The "Anis style" card: navy/gold framed money receipt (or payment voucher), in Bangla or English.
 * Everything is drawn at fixed positions with Java2D rather than flowed, so the slip is always exactly
 * one page: when there are more bills than fit, the whole card is laid out on a larger virtual page and
 * scaled down. The wording is specific to this card, so it lives here instead of in {@link PdfKit}.
 */
final class ReceiptCardPdf {

    private static final float PAGE_W = 7.3f * 72f, PAGE_H = 4.3f * 72f;
    /** Clear of most printers' 4-5 mm unprintable edge. */
    private static final float INSET = 12f;

    private static final Color NAVY = new Color(0x10, 0x24, 0x4A);
    private static final Color GOLD = new Color(0xB8, 0x86, 0x2B), GOLD_LIGHT = new Color(0xE3, 0xBC, 0x5C);
    private static final Color GREEN = new Color(0x05, 0x96, 0x69);
    private static final Color BAND = new Color(0xF8, 0xF9, 0xFC), HEAD = new Color(0xE1, 0xE7, 0xEF);
    private static final Color STRIPE = new Color(0xF0, 0xF3, 0xF9), GRID = new Color(0xCB, 0xD5, 0xE1);
    private static final Color GRID_DARK = new Color(0x94, 0xA3, 0xB8);

    private static final int LEFT = 0, CENTER = 1, RIGHT = 2;

    // section heights, top to bottom
    private static final float BAR = 7f, BISMI = 22f, HEADER = 52f, PARTY = 51f, PAD = 6f, FOOTER = 40f;
    private static final float ROW = 15f, TOTAL = 17f, MAX_ROW = 19f;

    private final Graphics2D g;
    private final boolean bn;

    private ReceiptCardPdf(Graphics2D g, boolean bn) { this.g = g; this.bn = bn; }

    static byte[] render(Map<String, Object> v, List<Map<String, Object>> allocs, boolean bn) {
        try {
            float scale = fit(v, allocs);
            Document doc = new Document(new Rectangle(PAGE_W, PAGE_H), 0, 0, 0, 0);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfWriter writer = PdfWriter.getInstance(doc, out);
            PdfKit.printActualSize(writer);
            doc.open();
            float w = PAGE_W / scale, h = PAGE_H / scale;
            PdfTemplate tpl = writer.getDirectContent().createTemplate(w, h);
            Graphics2D g = tpl.createGraphics(w, h);
            g.translate(INSET / scale, INSET / scale);
            new ReceiptCardPdf(g, bn).draw(v, allocs, w - 2 * INSET / scale, h - 2 * INSET / scale);
            g.dispose();
            writer.getDirectContent().addTemplate(tpl, scale, 0, 0, scale, 0, 0);
            doc.close();
            return out.toByteArray();
        } catch (DocumentException | IOException e) {
            throw new ApiException("Failed to generate money receipt");
        }
    }

    /** 1, or less when there are more bills than fit at full size. */
    private static float fit(Map<String, Object> v, List<Map<String, Object>> allocs) {
        int rows = allocs.size() + (advance(v, allocs).signum() > 0 ? 1 : 0);
        float tables = Math.max(ROW + rows * ROW + TOTAL, 3 * ROW + TOTAL);
        float needed = 2 * INSET + 2 * BAR + BISMI + HEADER + PARTY + 2 * PAD + tables + FOOTER;
        return Math.min(1f, PAGE_H / needed);
    }

    /** The same card as a PNG picture, for sending in a chat. */
    static byte[] image(Map<String, Object> v, List<Map<String, Object>> allocs, boolean bn) {
        try {
            float scale = fit(v, allocs), px = 3f;   // 3 pixels per point: sharp on a phone, about 200 KB
            BufferedImage img = new BufferedImage(Math.round(PAGE_W * px), Math.round(PAGE_H * px), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, img.getWidth(), img.getHeight());
            g.scale(px * scale, px * scale);
            g.translate(INSET / scale, INSET / scale);
            new ReceiptCardPdf(g, bn).draw(v, allocs, (PAGE_W - 2 * INSET) / scale, (PAGE_H - 2 * INSET) / scale);
            g.dispose();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(img, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new ApiException("Failed to generate money receipt");
        }
    }

    // ------------------------------------------------------------------ the card

    private void draw(Map<String, Object> v, List<Map<String, Object>> allocs, float w, float h) throws IOException {
        boolean receipt = "IN".equals(v.get("direction"));
        LocalDate paid = day(v.get("payment_date"));
        BigDecimal amount = num(v.get("amount"));
        Shape card = new RoundRectangle2D.Float(0, 0, w, h, 12, 12);

        // ---- frame: navy and gold bars, clipped to the rounded card ----
        Shape noClip = g.getClip();
        g.clip(card);
        fill(0, 0, w, 5, NAVY);
        fill(0, h - 5, w, 5, NAVY);
        goldBar(5, w);
        goldBar(h - BAR, w);
        fill(0, BAR, w, BISMI, BAND);
        fill(0, BAR + BISMI + HEADER, w, PARTY, BAND);
        g.setClip(noClip);

        // ---- bismillah and title pill ----
        float y = BAR;
        text(t("Bismillahir Rahmanir Rahim", "বিসমিল্লাহির রাহমানির রাহীম"), true, 12.5f, Color.BLACK, w / 2, y + BISMI / 2, CENTER, w * 0.4f);
        float metaW = 142f, metaX = w - 10 - metaW;
        pill(receipt ? t("Money Receipt", "মানি রিসিট") : t("Payment Voucher", "পরিশোধ ভাউচার"),
            10f, metaX + metaW / 2, y + BISMI / 2, 17f, 9f, 1.4f, NAVY);
        hLine(0, w, y + BISMI, 0.6f, GRID_DARK);
        y += BISMI;

        // ---- logo, company, receipt no / date ----
        float logoD = 40f;
        logo(10, y + (HEADER - logoD) / 2, logoD);
        float cx = 10 + logoD + 8, cw = metaX - cx - 6;
        float nameW = text(t("MIM ENTERPRISE", "মিম এন্টারপ্রাইজ"), true, 15f, Color.BLACK, cx, y + 13, LEFT, cw);
        String branch = t("Branch: Kawran Bazar", "শাখা: কারওয়ান বাজার");
        float bw = width(branch, true, 7.5f) + 10;
        box(cx + nameW + 6, y + 7, bw, 13, 4, STRIPE, GRID_DARK, 0.7f);
        text(branch, true, 7.5f, Color.BLACK, cx + nameW + 6 + bw / 2, y + 13.5f, CENTER, bw);
        pin(cx, y + 24.5f);
        text(t("1 No. City Corporation Market, Kawran Bazar, Tejgaon, Dhaka-1215.",
               "১ নং সিটি কর্পোরেশন মার্কেট, কারওয়ান বাজার, তেজগাঁও, ঢাকা-১২১৫।"),
            true, 8f, Color.BLACK, cx + 12, y + 28.5f, LEFT, cw - 12);
        String sp = pick(v.get("salesperson_name_bn"), v.get("salesperson_name"));
        if (receipt && !sp.isEmpty()) {
            person(cx, y + 37.5f);
            float sw = text(t("Sales Manager: ", "সেলস ম্যানেজার: ") + sp, true, 8f, Color.BLACK,
                cx + 12, y + 41.5f, LEFT, cw - 80);
            String mobile = str(v.get("salesperson_mobile"));
            if (!mobile.isEmpty()) {
                phone(cx + 12 + sw + 7, y + 37.5f);
                text(digits(mobile), true, 8f, Color.BLACK, cx + 12 + sw + 18, y + 41.5f, LEFT, 60);
            }
        }
        float metaY = y + 8, metaH = HEADER - 16;
        box(metaX, metaY, metaW, metaH, 5, Color.WHITE, NAVY, 0.8f);
        vLine(metaX + metaW / 2, metaY, metaY + metaH, 0.6f, GRID_DARK);
        float q1 = metaX + metaW / 4, q3 = metaX + metaW * 3 / 4, mw = metaW / 2 - 8;
        text(receipt ? t("Receipt No", "রিসিট নং") : t("Voucher No", "ভাউচার নং"), true, 7.5f, Color.BLACK, q1, metaY + 10, CENTER, mw);
        text(t("Date", "তারিখ"), true, 7.5f, Color.BLACK, q3, metaY + 10, CENTER, mw);
        text(MoneyReceiptPdf.shortNo(str(v.get("voucher_no"))), true, 9.5f, Color.BLACK, q1, metaY + 25, CENTER, mw);
        text(date(paid, "dd/MM/yyyy"), true, 9.5f, Color.BLACK, q3, metaY + 25, CENTER, mw);
        y += HEADER;
        hLine(0, w, y, 1.4f, NAVY);

        // ---- party (left) / amount box (right) ----
        float amtX = w * 0.44f, amtW = w - 10 - amtX, partyW = amtX - 20;
        String code = str(v.get("party_code"));
        float codeW = code.isEmpty() ? 0 : width(code, true, 8f) + 10;
        float pw = text(pick(v.get("party_name_bn"), v.get("party_name")), true, 12.5f, Color.BLACK,
            10, y + 14, LEFT, partyW - codeW - 5);
        if (codeW > 0) {
            box(10 + pw + 5, y + 7.5f, codeW, 13, 4, Color.BLACK, null, 0);
            text(code, true, 8f, Color.WHITE, 10 + pw + 5 + codeW / 2, y + 14, CENTER, codeW);
        }
        if (receipt)
            text(t("MIM Enterprise is very glad to receive your payment.", "মিম এন্টারপ্রাইজ আপনার পেমেন্ট পেয়ে অত্যন্ত আনন্দিত।"),
                false, 8.5f, Color.BLACK, 10, y + 29, LEFT, partyW);
        String chequeNo = str(v.get("cheque_no"));
        String bank = join(str(v.get("cheque_bank")), str(v.get("cheque_branch")));
        if (bank.isEmpty()) bank = str(v.get("bank_branch"));
        String drawn = join(chequeNo.isEmpty() ? "" : t("Cheque no: ", "চেক নং: ") + digits(chequeNo), bank);
        if (!drawn.isEmpty()) text(drawn, true, 8f, Color.BLACK, 10, y + 41, LEFT, partyW);

        box(amtX, y + 5, amtW, PARTY - 10, 6, Color.WHITE, NAVY, 1.4f);
        tick(amtX + 9, y + 9f);
        text(receipt ? t("Alhamdulillah · Payment Received", "আলহামদুলিল্লাহ · পেমেন্ট গৃহীত হয়েছে")
                     : t("Alhamdulillah · Payment Made", "আলহামদুলিল্লাহ · পেমেন্ট পরিশোধ হয়েছে"),
            true, 8.5f, Color.BLACK, amtX + 21, y + 13f, LEFT, amtW - 30);
        String mode = !chequeNo.isEmpty() ? t("Cheque", "চেক")
            : "BANK".equals(v.get("method")) ? t("Bank", "ব্যাংক") : t("Cash", "নগদ");
        String deposit = mode + " " + (receipt ? t("Deposit", "জমা") : t("Payment", "পরিশোধ"));
        text(t("Mode: ", "মাধ্যম: ") + deposit, true, 8.5f, Color.BLACK, amtX + 9, y + 27, LEFT, amtW * 0.4f);
        float takaW = text(t("Taka", "টাকা"), true, 9.5f, Color.BLACK, amtX + amtW - 9, y + 28, RIGHT, 40);
        text(money(amount), true, 16f, Color.BLACK, amtX + amtW - 13 - takaW, y + 27, RIGHT, amtW * 0.58f - 22 - takaW);
        text(t("In words: ", "কথায়: ") + (bn ? wordsBn(amount) : MoneyReceiptPdf.amountInWords(amount)),
            true, 8f, Color.BLACK, amtX + 9, y + 39.5f, LEFT, amtW - 18);
        y += PARTY;
        hLine(0, w, y, 1.4f, NAVY);

        // ---- the two tables share one height, filling whatever the fixed sections leave ----
        float ty = y + PAD, th = h - BAR - FOOTER - PAD - ty;
        float lw = (w - 28) * 0.43f;
        accountTable(v, receipt, deposit, amount, paid, 10, ty, lw, th);
        billTable(allocs, advance(v, allocs), receipt, paid, 18 + lw, ty, w - 28 - lw, th);

        // ---- footer ----
        y = h - BAR - FOOTER;
        hLine(0, w, y, 1.4f, NAVY);
        text(t("Speak the truth, Establish Namaz (Salah), and pay Zakat.", "সদা সত্য কথা বলুন, নামাজ কায়েম ও যাকাত আদায় করুন।"),
            true, 8.5f, Color.BLACK, w / 2, y + 8.5f, CENTER, w - 20);
        text(t("Mim Enterprise is always with you.", "মিম এন্টারপ্রাইজ সর্বদা আপনার সাথে আছে।"),
            true, 8.5f, Color.BLACK, w / 2, y + 20.5f, CENTER, w - 20);
        text(t("Ashik Mahmud Faruk, Managing Director, 01716630952", "আশিক মাহমুদ ফারুক, ব্যবস্থাপনা পরিচালক, ০১৭১৬৬৩০৯৫২"),
            false, 7.5f, Color.BLACK, w / 2, y + 32f, CENTER, w - 20);

        stroke(card, 1.6f, NAVY);
    }

    /** Previous due, this deposit, remaining due. */
    private void accountTable(Map<String, Object> v, boolean receipt, String deposit, BigDecimal amount, LocalDate paid,
                              float x, float y, float w, float h) {
        // a supplier's ledger is credit-normal: flip it so "owed" is positive either way
        BigDecimal before = num(v.get("balance_before")), after = num(v.get("balance_after"));
        if (!receipt) { before = before.negate(); after = after.negate(); }
        String advance = t("Advance Balance", "অগ্রিম জমা");
        float[] c = {w * 0.385f, w * 0.23f, w * 0.385f};
        int[] al = {LEFT, CENTER, RIGHT};

        Shape old = beginTable(x, y, w, h);
        float ry = y;
        row(x, ry, ROW, c, al, HEAD, 8f, GRID_DARK, t("Description", "বিবরণ"), t("Date", "তারিখ"), t("Amount", "পরিমাণ"));
        ry += ROW;
        float rowH = Math.min(MAX_ROW, (h - ROW - TOTAL) / 2);
        row(x, ry, rowH, c, al, Color.WHITE, 8.5f, GRID, before.signum() < 0 ? advance : t("Previous Due", "পূর্ববর্তী বকেয়া"),
            date(paid == null ? null : paid.minusDays(1), "dd/MM/yyyy"), money(before.abs()));
        ry += rowH;
        hLine(x, x + w, ry, 0.6f, GRID);
        row(x, ry, rowH, c, al, STRIPE, 8.5f, GRID, deposit, date(paid, "dd/MM/yyyy"), "-" + money(amount));
        ry += rowH;
        hLine(x, x + w, ry, 0.6f, GRID);
        float by = y + h - TOTAL;
        row(x, by, TOTAL, c, al, HEAD, 9f, GRID_DARK, after.signum() < 0 ? advance : t("Balance Due", "অবশিষ্ট বকেয়া"),
            date(paid, "dd/MM/yyyy"), money(after.abs()));
        hLine(x, x + w, by, 1.2f, NAVY);
        endTable(old, x, y, w, h);
    }

    /** Bills this payment settles, one row each, plus any part left on account. */
    private void billTable(List<Map<String, Object>> allocs, BigDecimal advance, boolean receipt, LocalDate paid,
                           float x, float y, float w, float h) {
        float[] c = {w * 0.31f, w * 0.17f, w * 0.22f, w * 0.08f, w * 0.22f};
        int[] al = {LEFT, CENTER, RIGHT, CENTER, CENTER};
        int n = allocs.size() + (advance.signum() > 0 ? 1 : 0);
        float rowH = Math.min(MAX_ROW, (h - ROW - TOTAL) / Math.max(1, n));

        Shape old = beginTable(x, y, w, h);
        row(x, y, ROW, c, al, HEAD, 8f, GRID_DARK, t("Bill No", "বিল নং"), t("Date", "তারিখ"),
            receipt ? t("Deposit", "জমা") : t("Payment", "পরিশোধ"), t("Days", "দিন"), t("Status", "অবস্থা"));
        float ry = y + ROW;
        BigDecimal total = advance;
        int i = 0;
        for (Map<String, Object> a : allocs) {
            LocalDate billDate = day(a.get("doc_date"));
            BigDecimal got = num(a.get("amount"));
            total = total.add(got);
            String days = paid == null || billDate == null ? "-" : digits(String.valueOf(ChronoUnit.DAYS.between(billDate, paid)));
            row(x, ry, rowH, c, al, i++ % 2 == 0 ? Color.WHITE : STRIPE, 8.5f, GRID,
                str(a.get("doc_no")), date(billDate, "dd/MM/yyyy"), money(got), days, "");
            boolean cleared = num(a.get("bill_paid")).compareTo(num(a.get("bill_amount"))) >= 0;
            pill(cleared ? t("Paid", "পরিশোধিত") : t("Partial", "জমা"), 7f, x + w - c[4] / 2, ry + rowH / 2, 11.5f, 5f, 0.7f, GREEN);
            ry += rowH;
            hLine(x, x + w, ry, 0.6f, GRID);
        }
        if (advance.signum() > 0) {
            row(x, ry, rowH, c, al, i % 2 == 0 ? Color.WHITE : STRIPE, 8.5f, GRID,
                t("Advance / on account", "অগ্রিম / হিসাবে জমা"), date(paid, "dd/MM/yyyy"), money(advance), "-", "-");
            hLine(x, x + w, ry + rowH, 0.6f, GRID);
        }
        float by = y + h - TOTAL;
        String count = digits(String.valueOf(allocs.size()));
        row(x, by, TOTAL, new float[]{c[0], c[1], c[2], c[3] + c[4]}, al, HEAD, 8.5f, GRID_DARK, t("Total", "মোট"),
            bn ? count + "টি বিল" : count + (allocs.size() == 1 ? " bill" : " bills"),
            money(total), bn ? count + "টি সমন্বয়কৃত" : count + " settled");
        hLine(x, x + w, by, 1.2f, NAVY);
        endTable(old, x, y, w, h);
    }

    // ------------------------------------------------------------------ drawing helpers

    private Shape beginTable(float x, float y, float w, float h) {
        Shape old = g.getClip();
        g.clip(new RoundRectangle2D.Float(x, y, w, h, 8, 8));
        fill(x, y, w, h, Color.WHITE);
        return old;
    }

    private void endTable(Shape oldClip, float x, float y, float w, float h) {
        g.setClip(oldClip);
        stroke(new RoundRectangle2D.Float(x, y, w, h, 8, 8), 0.8f, NAVY);
    }

    private void row(float x, float y, float h, float[] cols, int[] align, Color bg, float size, Color grid, String... cells) {
        float total = 0;
        for (float c : cols) total += c;
        fill(x, y, total, h, bg);
        for (int i = 0; i < cells.length; i++) {
            float pad = 5f, c = cols[i];
            float tx = align[i] == LEFT ? x + pad : align[i] == RIGHT ? x + c - pad : x + c / 2;
            text(cells[i], true, size, Color.BLACK, tx, y + h / 2, align[i], c - (align[i] == CENTER ? 4 : 2 * pad));
            if (i > 0) vLine(x, y, y + h, 0.6f, grid);
            x += c;
        }
    }

    /** One line centred vertically on cy, shrunk when wider than maxW. Returns the drawn width. */
    private float text(String s, boolean bold, float size, Color color, float x, float cy, int align, float maxW) {
        if (s == null || s.isEmpty()) return 0;
        float w = width(s, bold, size);
        if (w > maxW) { size *= maxW / w; w = maxW; }
        float left = align == RIGHT ? x - w : align == CENTER ? x - w / 2 : x;
        char[] chars = s.toCharArray();
        g.setColor(color);
        g.fill(BanglaPdf.font(bold, size).layoutGlyphVector(BanglaPdf.FRC, chars, 0, chars.length, Font.LAYOUT_LEFT_TO_RIGHT)
            .getOutline(left, cy + size * 0.32f));
        return w;
    }

    private static float width(String s, boolean bold, float size) { return BanglaPdf.width(s, bold, size); }

    private void pill(String s, float size, float cx, float cy, float h, float padX, float line, Color dot) {
        float d = size * 0.42f, tw = width(s, true, size), w = tw + d + 3 + 2 * padX, x = cx - w / 2;
        box(x, cy - h / 2, w, h, h, Color.WHITE, NAVY, line);
        g.setColor(dot);
        g.fill(new Ellipse2D.Float(x + padX, cy - d / 2, d, d));
        text(s, true, size, Color.BLACK, x + padX + d + 3, cy, LEFT, tw + 1);
    }

    private void box(float x, float y, float w, float h, float arc, Color bg, Color border, float line) {
        Shape s = new RoundRectangle2D.Float(x, y, w, h, arc, arc);
        g.setColor(bg);
        g.fill(s);
        if (border != null) stroke(s, line, border);
    }

    private void stroke(Shape s, float line, Color c) {
        g.setColor(c);
        g.setStroke(new BasicStroke(line));
        g.draw(s);
    }

    private void fill(float x, float y, float w, float h, Color c) {
        g.setColor(c);
        g.fill(new Rectangle2D.Float(x, y, w, h));
    }

    private void hLine(float x1, float x2, float y, float line, Color c) { stroke(new Line2D.Float(x1, y, x2, y), line, c); }
    private void vLine(float x, float y1, float y2, float line, Color c) { stroke(new Line2D.Float(x, y1, x, y2), line, c); }

    private void goldBar(float y, float w) {
        g.setPaint(new GradientPaint(0, y, GOLD, w / 2, y, GOLD_LIGHT));
        g.fill(new Rectangle2D.Float(0, y, w / 2 + 0.5f, 2));
        g.setPaint(new GradientPaint(w / 2, y, GOLD_LIGHT, w, y, GOLD));
        g.fill(new Rectangle2D.Float(w / 2, y, w / 2, 2));
    }

    private void logo(float x, float y, float d) throws IOException {
        try (InputStream is = ReceiptCardPdf.class.getResourceAsStream("/pdf/me-logo.jpg")) {
            BufferedImage img = is == null ? null : ImageIO.read(is);
            if (img == null) return;
            Shape old = g.getClip();
            g.clip(new Ellipse2D.Float(x, y, d, d));
            AffineTransform at = AffineTransform.getTranslateInstance(x, y);
            at.scale(d / img.getWidth(), d / img.getHeight());
            g.drawImage(img, at, null);
            g.setClip(old);
        }
    }

    // icons, 8 x 8 pt
    private void pin(float x, float y) {
        GeneralPath p = new GeneralPath();
        p.moveTo(x + 4, y + 8);
        p.curveTo(x + 2.4f, y + 6, x + 1, y + 4.6f, x + 1, y + 3);
        p.curveTo(x + 1, y - 1, x + 7, y - 1, x + 7, y + 3);
        p.curveTo(x + 7, y + 4.6f, x + 5.6f, y + 6, x + 4, y + 8);
        p.closePath();
        stroke(p, 0.8f, Color.BLACK);
        g.fill(new Ellipse2D.Float(x + 3, y + 2, 2, 2));
    }

    private void person(float x, float y) {
        stroke(new Ellipse2D.Float(x + 2.4f, y + 0.4f, 3.2f, 3.2f), 0.8f, Color.BLACK);
        GeneralPath p = new GeneralPath();
        p.moveTo(x + 0.8f, y + 7.6f);
        p.curveTo(x + 0.8f, y + 4.2f, x + 7.2f, y + 4.2f, x + 7.2f, y + 7.6f);
        p.closePath();
        stroke(p, 0.8f, Color.BLACK);
    }

    private void phone(float x, float y) {
        GeneralPath p = new GeneralPath();   // handset on a 24 x 24 grid
        p.moveTo(6.62, 10.79);
        p.curveTo(8.06, 13.62, 10.38, 15.93, 13.21, 17.38);
        p.lineTo(15.41, 15.18);
        p.curveTo(15.68, 14.91, 16.08, 14.82, 16.43, 14.94);
        p.curveTo(17.55, 15.31, 18.76, 15.51, 20, 15.51);
        p.curveTo(20.55, 15.51, 21, 15.96, 21, 16.51);
        p.lineTo(21, 20);
        p.curveTo(21, 20.55, 20.55, 21, 20, 21);
        p.curveTo(10.61, 21, 3, 13.39, 3, 4);
        p.curveTo(3, 3.45, 3.45, 3, 4, 3);
        p.lineTo(7.5, 3);
        p.curveTo(8.05, 3, 8.5, 3.45, 8.5, 4);
        p.curveTo(8.5, 5.25, 8.7, 6.45, 9.07, 7.57);
        p.curveTo(9.18, 7.92, 9.10, 8.31, 8.82, 8.59);
        p.closePath();
        AffineTransform at = AffineTransform.getTranslateInstance(x, y);
        at.scale(8 / 24.0, 8 / 24.0);
        g.setColor(Color.BLACK);
        g.fill(at.createTransformedShape(p));
    }

    private void tick(float x, float y) {
        g.setColor(Color.BLACK);
        g.fill(new Ellipse2D.Float(x, y, 8, 8));
        GeneralPath p = new GeneralPath();
        p.moveTo(x + 2.2f, y + 4.2f);
        p.lineTo(x + 3.5f, y + 5.5f);
        p.lineTo(x + 5.9f, y + 2.8f);
        stroke(p, 1f, Color.WHITE);
    }

    // ------------------------------------------------------------------ values

    private String t(String en, String bangla) { return bn ? bangla : en; }

    private String pick(Object nameBn, Object name) { return bn && !str(nameBn).isEmpty() ? str(nameBn) : str(name); }

    private static String str(Object o) { return o == null ? "" : o.toString().trim(); }

    private static String join(String a, String b) { return a.isEmpty() || b.isEmpty() ? a + b : a + ", " + b; }

    private static BigDecimal num(Object o) { return o instanceof BigDecimal b ? b : BigDecimal.ZERO; }

    private static LocalDate day(Object o) {
        return o instanceof java.sql.Date d ? d.toLocalDate() : o instanceof LocalDate l ? l : null;
    }

    /** The part of the payment not set against any bill. */
    private static BigDecimal advance(Map<String, Object> v, List<Map<String, Object>> allocs) {
        BigDecimal rest = num(v.get("amount"));
        for (Map<String, Object> a : allocs) rest = rest.subtract(num(a.get("amount")));
        return rest.max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
    }

    private String date(LocalDate d, String pattern) {
        return d == null ? "" : digits(d.format(DateTimeFormatter.ofPattern(pattern)));
    }

    private String digits(String s) {
        if (!bn) return s;
        StringBuilder sb = new StringBuilder(s.length());
        for (char ch : s.toCharArray()) sb.append(ch >= '0' && ch <= '9' ? (char) (ch - '0' + '০') : ch);
        return sb.toString();
    }

    /** English 1,030,492.18; Bangla ১০,৩০,৪৯২.১৮ (lakh / crore grouping). */
    private String money(BigDecimal b) {
        b = b.setScale(2, RoundingMode.HALF_UP);
        if (!bn) return String.format(Locale.ENGLISH, "%,.2f", b);
        String s = b.abs().toPlainString();
        StringBuilder sb = new StringBuilder(s);
        for (int i = s.indexOf('.') - 3; i > 0; i -= 2) sb.insert(i, ',');
        return digits((b.signum() < 0 ? "-" : "") + sb);
    }

    /** Bangla number names are irregular up to 99, so they are listed. */
    private static final String[] BN_WORDS = ("শূন্য এক দুই তিন চার পাঁচ ছয় সাত আট নয় "
        + "দশ এগারো বারো তেরো চৌদ্দ পনেরো ষোলো সতেরো আঠারো উনিশ "
        + "বিশ একুশ বাইশ তেইশ চব্বিশ পঁচিশ ছাব্বিশ সাতাশ আটাশ ঊনত্রিশ "
        + "ত্রিশ একত্রিশ বত্রিশ তেত্রিশ চৌত্রিশ পঁয়ত্রিশ ছত্রিশ সাঁইত্রিশ আটত্রিশ ঊনচল্লিশ "
        + "চল্লিশ একচল্লিশ বিয়াল্লিশ তেতাল্লিশ চুয়াল্লিশ পঁয়তাল্লিশ ছেচল্লিশ সাতচল্লিশ আটচল্লিশ ঊনপঞ্চাশ "
        + "পঞ্চাশ একান্ন বায়ান্ন তিপ্পান্ন চুয়ান্ন পঞ্চান্ন ছাপ্পান্ন সাতান্ন আটান্ন ঊনষাট "
        + "ষাট একষট্টি বাষট্টি তেষট্টি চৌষট্টি পঁয়ষট্টি ছেষট্টি সাতষট্টি আটষট্টি ঊনসত্তর "
        + "সত্তর একাত্তর বাহাত্তর তিয়াত্তর চুয়াত্তর পঁচাত্তর ছিয়াত্তর সাতাত্তর আটাত্তর ঊনআশি "
        + "আশি একাশি বিরাশি তিরাশি চুরাশি পঁচাশি ছিয়াশি সাতাশি আটাশি ঊননব্বই "
        + "নব্বই একানব্বই বিরানব্বই তিরানব্বই চুরানব্বই পঁচানব্বই ছিয়ানব্বই সাতানব্বই আটানব্বই নিরানব্বই").split(" ");

    /** 24600.00 -> "চব্বিশ হাজার ছয় শত টাকা মাত্র"; paisa only when there is any. */
    static String wordsBn(BigDecimal amount) {
        BigDecimal abs = amount.abs().setScale(2, RoundingMode.HALF_UP);
        long taka = abs.longValue();
        int paisa = abs.subtract(BigDecimal.valueOf(taka)).movePointRight(2).intValue();
        return (taka == 0 ? BN_WORDS[0] : groupBn(taka)) + " টাকা" + (paisa > 0 ? " " + BN_WORDS[paisa] + " পয়সা" : "") + " মাত্র";
    }

    private static String groupBn(long n) {
        StringBuilder sb = new StringBuilder();
        if (n >= 10_000_000) { sb.append(groupBn(n / 10_000_000)).append(" কোটি "); n %= 10_000_000; }
        if (n >= 100_000) { sb.append(BN_WORDS[(int) (n / 100_000)]).append(" লক্ষ "); n %= 100_000; }
        if (n >= 1000) { sb.append(BN_WORDS[(int) (n / 1000)]).append(" হাজার "); n %= 1000; }
        if (n >= 100) { sb.append(BN_WORDS[(int) (n / 100)]).append(" শত "); n %= 100; }
        if (n > 0) sb.append(BN_WORDS[(int) n]);
        return sb.toString().trim();
    }
}
