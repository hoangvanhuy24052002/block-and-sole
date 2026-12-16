package com.blockandsole.shared.pdf;

import java.io.IOException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

/**
 * A small cursor over the pages of a Letter-size PDF: writes lines top-down and starts a new page when the
 * space runs out. Used for invoices and purchase orders.
 */
public final class PdfWriter {

    public static final float MARGIN = 54;

    public final PDDocument doc;
    public final PDType1Font regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    public final PDType1Font bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
    public PDPageContentStream content;
    public float y;
    public float width;

    public PdfWriter(PDDocument doc) throws IOException {
        this.doc = doc;
        page();
    }

    public void page() throws IOException {
        if (content != null) {
            content.close();
        }
        PDPage page = new PDPage(PDRectangle.LETTER);
        doc.addPage(page);
        content = new PDPageContentStream(doc, page);
        width = page.getMediaBox().getWidth();
        y = page.getMediaBox().getHeight() - MARGIN;
    }

    public void ensure(float space) throws IOException {
        if (y - space < MARGIN) {
            page();
        }
    }

    public void down(float by) {
        y -= by;
    }

    public void text(PDType1Font font, float size, float x, String text) throws IOException {
        content.beginText();
        content.setFont(font, size);
        content.newLineAtOffset(x, y);
        content.showText(safe(font, text));
        content.endText();
    }

    public void textRight(PDType1Font font, float size, String text) throws IOException {
        String s = safe(font, text);
        text(font, size, width - MARGIN - font.getStringWidth(s) / 1000 * size, s);
    }

    public void label(String label, String value) throws IOException {
        text(bold, 10, MARGIN, label);
        text(regular, 10, MARGIN + 110, value);
        down(14);
    }

    public void total(String label, String value, boolean strong) throws IOException {
        PDType1Font font = strong ? bold : regular;
        float size = strong ? 12 : 10;
        text(font, size, width - MARGIN - 230, label);
        textRight(font, size, value);
        down(strong ? 18 : 15);
    }

    public void rule() throws IOException {
        content.setLineWidth(0.5f);
        content.moveTo(MARGIN, y);
        content.lineTo(width - MARGIN, y);
        content.stroke();
    }

    /** Shortens text to fit a column. */
    public String fit(String text, float max, float size) throws IOException {
        String s = safe(regular, text);
        if (regular.getStringWidth(s) / 1000 * size <= max) {
            return s;
        }
        while (s.length() > 1 && regular.getStringWidth(s + "...") / 1000 * size > max) {
            s = s.substring(0, s.length() - 1);
        }
        return s + "...";
    }

    public void close() throws IOException {
        content.close();
    }

    /** The standard PDF fonts cover Western European text; anything else prints as "?". */
    public static String safe(PDType1Font font, String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length());
        text.codePoints().forEach(cp -> {
            String ch = new String(Character.toChars(cp));
            try {
                font.encode(ch);
                out.append(ch);
            } catch (IOException | IllegalArgumentException e) {
                out.append('?');
            }
        });
        return out.toString();
    }
}
