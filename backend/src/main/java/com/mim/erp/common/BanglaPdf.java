package com.mim.erp.common;

import com.lowagie.text.Element;
import com.lowagie.text.Image;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfTemplate;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.awt.font.LineBreakMeasurer;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.GeneralPath;
import java.awt.geom.Point2D;
import java.text.AttributedString;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Bangla text for OpenPDF. OpenPDF's built-in fonts cannot shape Bengali (conjuncts and vowel
 * signs come out wrong), so the text is laid out by Java2D with the bundled Noto Sans Bengali
 * and drawn into the PDF as vector outlines. The font also covers Latin, so mixed text is fine.
 */
public final class BanglaPdf {
    private BanglaPdf() {}

    private static final Font REGULAR = load("/fonts/NotoSansBengali-Regular.ttf");
    private static final Font BOLD    = load("/fonts/NotoSansBengali-Bold.ttf");
    private static final FontRenderContext FRC = new FontRenderContext(null, true, true);

    private static Font load(String path) {
        try (var in = BanglaPdf.class.getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("Missing font resource " + path);
            return Font.createFont(Font.TRUETYPE_FONT, in);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot load Bangla font " + path, e);
        }
    }

    /** True when the text has Bengali characters (anything else prints fine in Helvetica). */
    public static boolean hasBengali(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= 0x0980 && ch <= 0x09FF) return true;
        }
        return false;
    }

    /** Per-document cache: repeated strings and glyphs are drawn once and reused. */
    public static final class Cache {
        private final Map<String, Image> images = new HashMap<>();
        private final Map<String, PdfTemplate> glyphs = new HashMap<>();
        Image get(String key) { return images.get(key); }
        void put(String key, Image img) { images.put(key, img); }
    }

    /**
     * Text wrapped to maxWidth (points), as a vector image exactly maxWidth wide. Java2D does the
     * shaping; each distinct shaped glyph is drawn once as a form XObject and placed by position,
     * which keeps the file small when thousands of names share the same glyphs.
     */
    public static Image text(PdfContentByte cb, Cache cache, String text, boolean bold, float size,
                             Color color, int align, float maxWidth) {
        Font f = (bold ? BOLD : REGULAR).deriveFont(size);
        char[] chars = text.toCharArray();
        AttributedString as = new AttributedString(text);
        as.addAttribute(TextAttribute.FONT, f);
        LineBreakMeasurer lbm = new LineBreakMeasurer(as.getIterator(), FRC);

        List<int[]> ranges = new ArrayList<>();
        List<TextLayout> lines = new ArrayList<>();
        float height = 0;
        while (lbm.getPosition() < chars.length) {
            int from = lbm.getPosition();
            TextLayout l = lbm.nextLayout(maxWidth);
            ranges.add(new int[]{from, lbm.getPosition()});
            lines.add(l);
            height += l.getAscent() + l.getDescent() + l.getLeading();
        }

        PdfTemplate tpl = cb.createTemplate(maxWidth, height);
        float y = 0;
        for (int n = 0; n < lines.size(); n++) {
            TextLayout l = lines.get(n);
            y += l.getAscent();
            float lw = l.getAdvance();
            float x0 = align == Element.ALIGN_RIGHT ? maxWidth - lw
                     : align == Element.ALIGN_CENTER ? (maxWidth - lw) / 2f : 0f;
            GlyphVector gv = f.layoutGlyphVector(FRC, chars, ranges.get(n)[0], ranges.get(n)[1],
                Font.LAYOUT_LEFT_TO_RIGHT);
            for (int i = 0; i < gv.getNumGlyphs(); i++) {
                Shape outline = gv.getGlyphOutline(i);
                if (outline.getBounds2D().isEmpty()) continue; // space
                Point2D p = gv.getGlyphPosition(i);
                PdfTemplate g = glyph(cb, cache, gv.getGlyphCode(i), outline, p, bold, size, color);
                // glyph template: baseline sits GLYPH_BASE*size above its bottom edge, origin PAD*size in
                tpl.addTemplate(g, x0 + (float) p.getX() - GLYPH_PAD * size,
                                   (height - y) - GLYPH_BASE * size);
            }
            y += l.getDescent() + l.getLeading();
        }

        try {
            return Image.getInstance(tpl);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static final float GLYPH_PAD = 1f, GLYPH_BASE = 0.8f, GLYPH_W = 3f, GLYPH_H = 2.6f;

    private static PdfTemplate glyph(PdfContentByte cb, Cache cache, int code, Shape outline, Point2D pos,
                                     boolean bold, float size, Color color) {
        String key = code + "|" + bold + "|" + size + "|" + color.getRGB();
        PdfTemplate g = cache.glyphs.get(key);
        if (g != null) return g;
        float w = GLYPH_W * size, h = GLYPH_H * size;
        g = cb.createTemplate(w, h);
        Graphics2D g2 = g.createGraphics(w, h);
        g2.setColor(color);
        g2.fill(AffineTransform.getTranslateInstance(GLYPH_PAD * size - pos.getX(),
                                                     h - GLYPH_BASE * size - pos.getY())
                .createTransformedShape(outline));
        g2.dispose();
        cache.glyphs.put(key, g);
        return g;
    }

    /** A small solid heart mark, drawn as a vector shape (not a font glyph, so it never depends on
     *  font coverage) — for simple decorative accents around a title line. */
    public static Image heart(PdfContentByte cb, float size, Color color) {
        PdfTemplate tpl = cb.createTemplate(size, size);
        Graphics2D g2 = tpl.createGraphics(size, size);
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setColor(color);
        GeneralPath p = new GeneralPath();
        p.moveTo(0.5f * size, 0.90f * size);
        p.curveTo(0.15f * size, 0.65f * size, -0.05f * size, 0.40f * size, 0.08f * size, 0.20f * size);
        p.curveTo(0.18f * size, 0.02f * size, 0.42f * size, 0.02f * size, 0.5f * size, 0.22f * size);
        p.curveTo(0.58f * size, 0.02f * size, 0.82f * size, 0.02f * size, 0.92f * size, 0.20f * size);
        p.curveTo(1.05f * size, 0.40f * size, 0.85f * size, 0.65f * size, 0.5f * size, 0.90f * size);
        p.closePath();
        g2.fill(p);
        g2.dispose();
        try {
            return Image.getInstance(tpl);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Text framed by an oval ring (e.g. a stamp-style section title). */
    public static Image ovalRing(PdfContentByte cb, String text, boolean bold, float size,
                                 Color textColor, Color ringColor, float padX, float padY, float strokeWidth) {
        Font f = (bold ? BOLD : REGULAR).deriveFont(size);
        AttributedString as = new AttributedString(text);
        as.addAttribute(TextAttribute.FONT, f);
        TextLayout layout = new TextLayout(as.getIterator(), FRC);
        float textW = layout.getAdvance();
        float ascent = layout.getAscent(), descent = layout.getDescent();

        float w = textW + 2 * padX, h = ascent + descent + 2 * padY;
        PdfTemplate tpl = cb.createTemplate(w, h);
        Graphics2D g2 = tpl.createGraphics(w, h);
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setColor(ringColor);
        g2.setStroke(new BasicStroke(strokeWidth));
        g2.draw(new Ellipse2D.Float(strokeWidth / 2f, strokeWidth / 2f, w - strokeWidth, h - strokeWidth));
        g2.setColor(textColor);
        layout.draw(g2, (w - textW) / 2f, padY + ascent);
        g2.dispose();

        try {
            return Image.getInstance(tpl);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Text on a filled capsule/pill background (e.g. a status chip or a solid title badge), optionally
     *  rimmed with a thin border of its own colour. */
    public static Image pill(PdfContentByte cb, String text, boolean bold, float size,
                             Color textColor, Color bgColor, Color borderColor, float padX, float padY) {
        return pill(cb, text, bold, size, textColor, bgColor, borderColor, padX, padY, null);
    }

    /** Same, with a small filled dot (e.g. a gold bullet) preceding the text — a title-badge accent. */
    public static Image pill(PdfContentByte cb, String text, boolean bold, float size,
                             Color textColor, Color bgColor, Color borderColor, float padX, float padY, Color dotColor) {
        Font f = (bold ? BOLD : REGULAR).deriveFont(size);
        AttributedString as = new AttributedString(text);
        as.addAttribute(TextAttribute.FONT, f);
        TextLayout layout = new TextLayout(as.getIterator(), FRC);
        float textW = layout.getAdvance();
        float ascent = layout.getAscent(), descent = layout.getDescent();
        float dotD = dotColor == null ? 0f : size * 0.32f;
        float dotGap = dotColor == null ? 0f : size * 0.35f;

        float w = textW + dotD + dotGap + 2 * padX, h = ascent + descent + 2 * padY;
        PdfTemplate tpl = cb.createTemplate(w, h);
        Graphics2D g2 = tpl.createGraphics(w, h);
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        float sw = borderColor == null ? 0f : 1f;
        java.awt.geom.RoundRectangle2D.Float shape = new java.awt.geom.RoundRectangle2D.Float(
            sw / 2f, sw / 2f, w - sw, h - sw, h, h);
        if (bgColor != null) { g2.setColor(bgColor); g2.fill(shape); }
        if (borderColor != null) { g2.setColor(borderColor); g2.setStroke(new BasicStroke(sw)); g2.draw(shape); }
        float textX = (w - textW + dotD + dotGap) / 2f;
        if (dotColor != null) {
            g2.setColor(dotColor);
            g2.fill(new java.awt.geom.Ellipse2D.Float(textX - dotGap - dotD, h / 2f - dotD / 2f, dotD, dotD));
        }
        g2.setColor(textColor);
        layout.draw(g2, textX, padY + ascent);
        g2.dispose();

        try {
            return Image.getInstance(tpl);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** One same-weight run within a {@link #mixedLine}. */
    public record Run(String text, boolean bold) {}

    /**
     * Single line mixing bold and regular runs (e.g. date + BOLD word + label) on one shared
     * baseline — rendering each run as its own image and placing them side by side would let each
     * one centre independently and visibly bob up/down against its neighbours, since a raster
     * run's own bounding box isn't symmetric around its baseline. One shared ascent/height for the
     * whole line avoids that.
     */
    public static Image mixedLine(PdfContentByte cb, Cache cache, List<Run> runs, float size, Color color) {
        Font baseFont = REGULAR.deriveFont(size);
        AttributedString baseAs = new AttributedString(" ");
        baseAs.addAttribute(TextAttribute.FONT, baseFont);
        TextLayout baseLayout = new TextLayout(baseAs.getIterator(), FRC);
        float ascent = baseLayout.getAscent(), height = ascent + baseLayout.getDescent() + baseLayout.getLeading();

        float[] widths = new float[runs.size()];
        float total = 0;
        for (int i = 0; i < runs.size(); i++) {
            widths[i] = width(runs.get(i).text(), runs.get(i).bold(), size);
            total += widths[i];
        }

        PdfTemplate tpl = cb.createTemplate(Math.max(total, 1f), height);
        float x = 0;
        for (int i = 0; i < runs.size(); i++) {
            String text = runs.get(i).text();
            if (text != null && !text.isEmpty()) {
                boolean bold = runs.get(i).bold();
                Font f = (bold ? BOLD : REGULAR).deriveFont(size);
                char[] chars = text.toCharArray();
                GlyphVector gv = f.layoutGlyphVector(FRC, chars, 0, chars.length, Font.LAYOUT_LEFT_TO_RIGHT);
                for (int g = 0; g < gv.getNumGlyphs(); g++) {
                    Shape outline = gv.getGlyphOutline(g);
                    if (outline.getBounds2D().isEmpty()) continue;
                    Point2D p = gv.getGlyphPosition(g);
                    PdfTemplate glyphTpl = glyph(cb, cache, gv.getGlyphCode(g), outline, p, bold, size, color);
                    tpl.addTemplate(glyphTpl, x + (float) p.getX() - GLYPH_PAD * size, (height - ascent) - GLYPH_BASE * size);
                }
            }
            x += widths[i];
        }
        try {
            return Image.getInstance(tpl);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Natural width in points of the unwrapped text, for tight-fit sizing. */
    public static float width(String text, boolean bold, float size) {
        if (text == null || text.isEmpty()) return 0f;
        Font f = (bold ? BOLD : REGULAR).deriveFont(size);
        AttributedString as = new AttributedString(text);
        as.addAttribute(TextAttribute.FONT, f);
        TextLayout l = new TextLayout(as.getIterator(), FRC);
        return l.getAdvance();
    }

    /** A table cell holding Bangla text; colWidth is the full column width in points. */
    public static PdfPCell cell(PdfContentByte cb, Cache cache, String text, boolean bold, float size,
                                Color color, int align, float colWidth, float padV, float padH) {
        PdfPCell c;
        if (text == null || text.isBlank()) {
            c = new PdfPCell();
        } else {
            String key = text + "|" + bold + "|" + size + "|" + color.getRGB() + "|" + align + "|" + colWidth;
            Image img = cache.get(key);
            if (img == null) {
                img = text(cb, cache, text, bold, size, color, align, colWidth - 2 * padH);
                cache.put(key, img);
            }
            c = new PdfPCell(img, false);
        }
        c.setHorizontalAlignment(align);
        c.setPaddingTop(padV);
        c.setPaddingBottom(padV);
        c.setPaddingLeft(padH);
        c.setPaddingRight(padH);
        return c;
    }
}
