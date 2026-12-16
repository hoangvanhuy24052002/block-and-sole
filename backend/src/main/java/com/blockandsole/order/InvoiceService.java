package com.blockandsole.order;

import com.blockandsole.order.OrderApi.ItemView;
import com.blockandsole.order.OrderApi.OrderView;
import com.blockandsole.order.OrderApi.TaxView;
import com.blockandsole.settings.SettingService;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The invoice of a paid order as a PDF (spec section 11): what was bought, the tax per tax type and the
 * business tax number from settings. Built from the order's copied details, so later edits never change it.
 */
@Service
public class InvoiceService {

    private static final float MARGIN = 54;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.CANADA);

    private final OrderService orders;
    private final SettingService settings;
    private final JdbcClient jdbc;

    InvoiceService(OrderService orders, SettingService settings, JdbcClient jdbc) {
        this.orders = orders;
        this.settings = settings;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public byte[] invoice(long orderId) {
        OrderView o = orders.view(orderId);
        if (!o.invoiceAvailable()) {
            throw new ApiException(ErrorCode.NOT_FOUND, "The invoice is ready once the order is paid.");
        }
        String lastName = jdbc.sql("SELECT last_name FROM customer_order WHERE id = :id").param("id", orderId)
                .query(String.class).single();
        ZoneId zone = settings.text("store.time-zone").map(ZoneId::of).orElse(ZoneId.of("America/Toronto"));
        String store = settings.text("store.name").orElse("Block & Sole");
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDDocumentInformation info = doc.getDocumentInformation();
            info.setTitle("Invoice " + o.orderNumber());
            info.setAuthor(store);
            Writer w = new Writer(doc);

            w.text(w.bold, 22, MARGIN, "INVOICE");
            w.textRight(w.bold, 14, store);
            w.down(18);
            w.textRight(w.regular, 9, settings.text("store.support-email").orElse(""));
            w.down(12);
            w.textRight(w.regular, 9, settings.text("store.tax-number").orElse(""));
            w.down(28);

            w.label("Invoice number", "INV-" + o.orderNumber());
            w.label("Order number", o.orderNumber());
            w.label("Order date", DATE.format(o.createdAt().atZone(zone)));
            w.label("Paid", DATE.format(o.paidAt().atZone(zone)));
            if ("REFUNDED".equals(o.paymentStatus()) || "PARTIALLY_REFUNDED".equals(o.paymentStatus())) {
                w.label("Payment", "REFUNDED".equals(o.paymentStatus()) ? "Refunded in full" : "Partly refunded");
            }
            w.down(10);

            float top = w.y;
            w.text(w.bold, 10, MARGIN, "Billed to");
            w.down(14);
            w.text(w.regular, 10, MARGIN, o.firstName() + " " + lastName);
            w.down(13);
            w.text(w.regular, 10, MARGIN, o.email());
            float leftEnd = w.y;
            w.y = top;
            float col = MARGIN + 260;
            w.text(w.bold, 10, col, "PICKUP".equals(o.deliveryMethod()) ? "Pickup at" : "Shipped to");
            w.down(14);
            List<String> where = "PICKUP".equals(o.deliveryMethod())
                    ? List.of(o.pickupStore() == null ? "Store" : o.pickupStore()) : o.address();
            for (String line : where) {
                w.text(w.regular, 10, col, line);
                w.down(13);
            }
            w.y = Math.min(w.y, leftEnd) - 22;

            float[] cols = {MARGIN, MARGIN + 300, MARGIN + 340, MARGIN + 410};
            w.rule();
            w.down(14);
            w.text(w.bold, 9, cols[0], "Item");
            w.text(w.bold, 9, cols[1], "Qty");
            w.text(w.bold, 9, cols[2], "Unit price");
            w.text(w.bold, 9, cols[3], "Discount");
            w.textRight(w.bold, 9, "Amount");
            w.down(8);
            w.rule();
            w.down(16);
            for (ItemView item : o.items()) {
                w.ensure(40);
                w.text(w.regular, 10, cols[0], w.fit(item.brand() + " " + item.name(), 290, 10));
                w.text(w.regular, 10, cols[1], String.valueOf(item.quantity()));
                w.text(w.regular, 10, cols[2], money(item.unitPrice()));
                w.text(w.regular, 10, cols[3], item.discount().signum() == 0 ? "" : "-" + money(item.discount()));
                w.textRight(w.regular, 10, money(item.lineTotal()));
                w.down(12);
                w.text(w.regular, 8, cols[0], w.fit(item.colourway() + " / Size " + item.size() + " / SKU " + item.sku(), 290, 8));
                w.down(18);
            }
            w.rule();
            w.down(18);

            w.ensure(140);
            w.total("Subtotal", money(o.subtotal()), false);
            if (o.discount().signum() > 0) {
                w.total(o.couponCode() == null ? "Discount" : "Discount (" + o.couponCode() + ")", "-" + money(o.discount()), false);
            }
            w.total("Delivery", o.shipping().signum() == 0 ? "Free" : money(o.shipping()), false);
            for (TaxView t : o.taxes()) {
                w.total(t.type() + " " + percent(t.rate()), money(t.amount()), false);
            }
            w.down(4);
            w.total("Total (" + o.currency() + ")", money(o.total()), true);
            w.down(24);
            w.text(w.regular, 8, MARGIN, "All amounts in Canadian dollars. Thank you for shopping with " + store + ".");
            w.close();

            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not build the invoice PDF", e);
        }
    }

    static String money(BigDecimal amount) {
        return "$" + amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    static String percent(BigDecimal rate) {
        return rate.multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString() + "%";
    }

    /** A small cursor over the pages: writes lines top-down and starts a new page when the space runs out. */
    private static final class Writer {
        final PDDocument doc;
        final PDType1Font regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        final PDType1Font bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
        PDPageContentStream content;
        float y;
        float width;

        Writer(PDDocument doc) throws IOException {
            this.doc = doc;
            page();
        }

        void page() throws IOException {
            if (content != null) {
                content.close();
            }
            PDPage page = new PDPage(PDRectangle.LETTER);
            doc.addPage(page);
            content = new PDPageContentStream(doc, page);
            width = page.getMediaBox().getWidth();
            y = page.getMediaBox().getHeight() - MARGIN;
        }

        void ensure(float space) throws IOException {
            if (y - space < MARGIN) {
                page();
            }
        }

        void down(float by) {
            y -= by;
        }

        void text(PDType1Font font, float size, float x, String text) throws IOException {
            content.beginText();
            content.setFont(font, size);
            content.newLineAtOffset(x, y);
            content.showText(safe(font, text));
            content.endText();
        }

        void textRight(PDType1Font font, float size, String text) throws IOException {
            String s = safe(font, text);
            text(font, size, width - MARGIN - font.getStringWidth(s) / 1000 * size, s);
        }

        void label(String label, String value) throws IOException {
            text(bold, 10, MARGIN, label);
            text(regular, 10, MARGIN + 110, value);
            down(14);
        }

        void total(String label, String value, boolean strong) throws IOException {
            PDType1Font font = strong ? bold : regular;
            float size = strong ? 12 : 10;
            text(font, size, width - MARGIN - 230, label);
            textRight(font, size, value);
            down(strong ? 18 : 15);
        }

        void rule() throws IOException {
            content.setLineWidth(0.5f);
            content.moveTo(MARGIN, y);
            content.lineTo(width - MARGIN, y);
            content.stroke();
        }

        /** Shortens text to fit a column. */
        String fit(String text, float max, float size) throws IOException {
            String s = safe(regular, text);
            if (regular.getStringWidth(s) / 1000 * size <= max) {
                return s;
            }
            while (s.length() > 1 && regular.getStringWidth(s + "...") / 1000 * size > max) {
                s = s.substring(0, s.length() - 1);
            }
            return s + "...";
        }

        void close() throws IOException {
            content.close();
        }

        /** The standard PDF fonts cover Western European text; anything else prints as "?". */
        static String safe(PDType1Font font, String text) {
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


}
