package com.blockandsole.order;

import com.blockandsole.order.OrderAdminApi.Item;
import com.blockandsole.order.OrderAdminApi.OrderView;
import com.blockandsole.settings.SettingService;
import com.blockandsole.shared.pdf.PdfWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.stereotype.Component;

/**
 * The packing slip that goes in the box (spec section 11): what is in the order, where it goes, no prices.
 * Units already shipped in earlier boxes are shown as such.
 */
@Component
class PackingSlipPdf {

    private static final float MARGIN = PdfWriter.MARGIN;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.CANADA);

    private final SettingService settings;

    PackingSlipPdf(SettingService settings) {
        this.settings = settings;
    }

    byte[] render(OrderView o) {
        String store = settings.text("store.name").orElse("Block & Sole");
        ZoneId zone = settings.text("store.time-zone").map(ZoneId::of).orElse(ZoneId.of("America/Toronto"));
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.getDocumentInformation().setTitle("Packing slip " + o.orderNumber());
            doc.getDocumentInformation().setAuthor(store);
            PdfWriter w = new PdfWriter(doc);
            w.text(w.bold, 22, MARGIN, "PACKING SLIP");
            w.textRight(w.bold, 14, store);
            w.down(18);
            w.textRight(w.regular, 9, settings.text("store.support-email").orElse(""));
            w.down(28);

            w.label("Order number", o.orderNumber());
            w.label("Order date", DATE.format(o.createdAt().atZone(zone)));
            w.label("Customer", o.customer().firstName() + " " + o.customer().lastName());
            w.down(6);
            boolean pickup = "PICKUP".equals(o.deliveryMethod());
            w.text(w.bold, 10, MARGIN, pickup ? "Pickup at" : "Ship to");
            w.down(14);
            List<String> where = pickup && o.pickupStore() != null
                    ? List.of(o.pickupStore().name(), o.pickupStore().city()) : o.shippingAddress();
            for (String line : where) {
                w.text(w.regular, 10, MARGIN, line);
                w.down(13);
            }
            w.down(14);

            float[] cols = {MARGIN, MARGIN + 120, MARGIN + 380, MARGIN + 440};
            w.rule();
            w.down(14);
            w.text(w.bold, 9, cols[0], "SKU");
            w.text(w.bold, 9, cols[1], "Item");
            w.text(w.bold, 9, cols[2], "Size");
            w.text(w.bold, 9, cols[3], "Qty");
            w.textRight(w.bold, 9, "Packed");
            w.down(8);
            w.rule();
            w.down(16);
            int units = 0;
            for (Item item : o.items()) {
                if (item.quantity() == item.cancelledQuantity()) {
                    continue;
                }
                w.ensure(40);
                w.text(w.regular, 9, cols[0], w.fit(item.sku(), 115, 9));
                w.text(w.regular, 9, cols[1], w.fit(item.brandName() + " " + item.productName(), 250, 9));
                w.text(w.regular, 9, cols[2], item.sizeLabel());
                w.text(w.regular, 9, cols[3], String.valueOf(item.quantity() - item.cancelledQuantity()));
                w.textRight(w.regular, 9, item.shipped() > 0 ? item.shipped() + " sent earlier" : "[   ]");
                w.down(12);
                w.text(w.regular, 8, cols[1], w.fit(item.colourway(), 250, 8));
                w.down(18);
                units += item.quantity() - item.cancelledQuantity();
            }
            w.rule();
            w.down(18);
            w.text(w.bold, 10, MARGIN, units + (units == 1 ? " unit" : " units") + " in this order");
            w.down(30);
            w.text(w.regular, 9, MARGIN, "Packed by: ______________________      Checked by: ______________________");
            w.down(28);
            w.text(w.regular, 8, MARGIN, "Thank you for shopping with " + store + ". Keep this slip with your order.");
            w.close();
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not build the packing slip PDF", e);
        }
    }
}
