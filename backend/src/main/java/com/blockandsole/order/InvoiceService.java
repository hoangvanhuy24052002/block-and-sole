package com.blockandsole.order;

import com.blockandsole.order.OrderApi.ItemView;
import com.blockandsole.order.OrderApi.OrderView;
import com.blockandsole.order.OrderApi.TaxView;
import com.blockandsole.settings.SettingService;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.pdf.PdfWriter;
import com.blockandsole.shared.i18n.Lang;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The invoice of a paid order as a PDF (spec section 11): what was bought, the tax per tax type and the
 * business tax number from settings. Built from the order's copied details, so later edits never change it.
 */
@Service
public class InvoiceService {

    private static final float MARGIN = PdfWriter.MARGIN;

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
        // The language of the page the invoice was asked from: the storefront in French, the admin in English (D110).
        Lang l = Lang.ofRequest();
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
            info.setTitle(l.t("Invoice ", "Facture ") + o.orderNumber());
            info.setAuthor(store);
            PdfWriter w = new PdfWriter(doc);

            w.text(w.bold, 22, MARGIN, l.t("INVOICE", "FACTURE"));
            w.textRight(w.bold, 14, store);
            w.down(18);
            w.textRight(w.regular, 9, settings.text("store.support-email").orElse(""));
            w.down(12);
            w.textRight(w.regular, 9, settings.text("store.tax-number").orElse(""));
            var address = settings.text("store.address");
            if (address.isPresent()) {
                w.down(12);
                w.textRight(w.regular, 9, w.fit(address.get(), 300, 9));
            }
            w.down(28);

            w.label(l.t("Invoice number", "Numéro de facture"), "INV-" + o.orderNumber());
            w.label(l.t("Order number", "Numéro de commande"), o.orderNumber());
            w.label(l.t("Order date", "Date de commande"), l.date(o.createdAt().atZone(zone).toLocalDate()));
            w.label(l.t("Paid", "Payée le"), l.date(o.paidAt().atZone(zone).toLocalDate()));
            if ("REFUNDED".equals(o.paymentStatus()) || "PARTIALLY_REFUNDED".equals(o.paymentStatus())) {
                w.label(l.t("Payment", "Paiement"), "REFUNDED".equals(o.paymentStatus())
                        ? l.t("Refunded in full", "Remboursée en entier") : l.t("Partly refunded", "Remboursée en partie"));
            }
            w.down(10);

            float top = w.y;
            w.text(w.bold, 10, MARGIN, l.t("Billed to", "Facturé à"));
            w.down(14);
            w.text(w.regular, 10, MARGIN, o.firstName() + " " + lastName);
            w.down(13);
            w.text(w.regular, 10, MARGIN, o.email());
            float leftEnd = w.y;
            w.y = top;
            float col = MARGIN + 260;
            w.text(w.bold, 10, col, "PICKUP".equals(o.deliveryMethod())
                    ? l.t("Pickup at", "Ramassage à") : l.t("Shipped to", "Livré à"));
            w.down(14);
            List<String> where = "PICKUP".equals(o.deliveryMethod())
                    ? List.of(o.pickupStore() == null ? l.t("Store", "Magasin") : o.pickupStore()) : o.address();
            for (String line : where) {
                w.text(w.regular, 10, col, line);
                w.down(13);
            }
            w.y = Math.min(w.y, leftEnd) - 22;

            float[] cols = {MARGIN, MARGIN + 300, MARGIN + 340, MARGIN + 410};
            w.rule();
            w.down(14);
            w.text(w.bold, 9, cols[0], l.t("Item", "Article"));
            w.text(w.bold, 9, cols[1], l.t("Qty", "Qté"));
            w.text(w.bold, 9, cols[2], l.t("Unit price", "Prix unit."));
            w.text(w.bold, 9, cols[3], l.t("Discount", "Rabais"));
            w.textRight(w.bold, 9, l.t("Amount", "Montant"));
            w.down(8);
            w.rule();
            w.down(16);
            for (ItemView item : o.items()) {
                w.ensure(40);
                w.text(w.regular, 10, cols[0], w.fit(item.brand() + " " + item.name(), 290, 10));
                w.text(w.regular, 10, cols[1], String.valueOf(item.quantity()));
                w.text(w.regular, 10, cols[2], l.money(item.unitPrice()));
                w.text(w.regular, 10, cols[3], item.discount().signum() == 0 ? "" : "-" + l.money(item.discount()));
                w.textRight(w.regular, 10, l.money(item.lineTotal()));
                w.down(12);
                w.text(w.regular, 8, cols[0], w.fit(item.colourway() + l.t(" / Size ", " / Pointure ") + item.size() + " / SKU " + item.sku(), 290, 8));
                w.down(18);
            }
            w.rule();
            w.down(18);

            w.ensure(140);
            w.total(l.t("Subtotal", "Sous-total"), l.money(o.subtotal()), false);
            BigDecimal promotion = o.promotionDiscount() == null ? BigDecimal.ZERO : o.promotionDiscount();
            if (promotion.signum() > 0) {
                w.total(w.fit(l.t("Promotion (", "Promotion (") + o.promotionName() + ")", 200, 10), "-" + l.money(promotion), false);
            }
            BigDecimal couponPart = o.discount().subtract(promotion).subtract(o.rewardDiscount());
            if (couponPart.signum() > 0) {
                w.total(o.couponCode() == null ? l.t("Discount", "Rabais") : l.t("Discount (", "Rabais (") + o.couponCode() + ")", "-" + l.money(couponPart), false);
            }
            if (o.rewardDiscount().signum() > 0) {
                w.total(l.t(String.format(java.util.Locale.CANADA, "Rewards (%,d points)", o.rewardPoints()),
                        "Récompenses (" + o.rewardPoints() + " points)"), "-" + l.money(o.rewardDiscount()), false);
            }
            w.total(l.t("Delivery", "Livraison"), o.shipping().signum() == 0 ? l.t("Free", "Gratuite") : l.money(o.shipping()), false);
            for (TaxView t : o.taxes()) {
                w.total(taxName(l, t.type()) + " " + l.t(percent(t.rate()), percent(t.rate()).replace("%", "\u00a0%")), l.money(t.amount()), false);
            }
            w.down(4);
            w.total("Total (" + o.currency() + ")", l.money(o.total()), true);
            if (o.giftCardAmount() != null && o.giftCardAmount().signum() > 0) {
                w.total(l.t("Paid by gift card ending ", "Payé par carte-cadeau se terminant par ") + o.giftCardLast4(), l.money(o.giftCardAmount()), false);
                w.total(l.t("Paid by card", "Payé par carte"), l.money(o.total().subtract(o.giftCardAmount())), false);
            }
            BigDecimal refunded = jdbc.sql("SELECT refunded_total FROM customer_order WHERE id = :id").param("id", orderId)
                    .query(BigDecimal.class).single();
            if (refunded.signum() > 0) {
                w.total(l.t("Refunded", "Remboursé"), "-" + l.money(refunded), false);
            }
            w.down(24);
            w.text(w.regular, 8, MARGIN, l.t("All amounts in Canadian dollars. Thank you for shopping with " + store + ".",
                    "Tous les montants sont en dollars canadiens. Merci d’avoir magasiné chez " + store + "."));
            w.close();

            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not build the invoice PDF", e);
        }
    }

    /** GST, HST, PST and QST are TPS, TVH, TVP and TVQ in French. */
    private static String taxName(Lang l, String type) {
        if (!l.fr()) {
            return type;
        }
        return switch (type) {
            case "GST" -> "TPS";
            case "HST" -> "TVH";
            case "PST" -> "TVP";
            case "QST" -> "TVQ";
            default -> type;
        };
    }

    static String money(BigDecimal amount) {
        return "$" + amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    static String percent(BigDecimal rate) {
        return rate.multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString() + "%";
    }
}
