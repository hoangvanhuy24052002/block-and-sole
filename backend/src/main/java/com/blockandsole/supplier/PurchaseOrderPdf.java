package com.blockandsole.supplier;

import com.blockandsole.inventory.InventoryAdminApi.PurchaseOrderLine;
import com.blockandsole.inventory.InventoryAdminApi.PurchaseOrderView;
import com.blockandsole.settings.SettingService;
import com.blockandsole.shared.pdf.PdfWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.stereotype.Component;

/**
 * A purchase order as a PDF for staff to send to the supplier themselves (owner's choice: the store sends no
 * email). Costs are printed only when the person downloading it may see them.
 */
@Component
public class PurchaseOrderPdf {

    private static final float MARGIN = PdfWriter.MARGIN;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.CANADA);

    private final SettingService settings;

    PurchaseOrderPdf(SettingService settings) {
        this.settings = settings;
    }

    public byte[] render(PurchaseOrderView po) {
        String store = settings.text("store.name").orElse("Block & Sole");
        ZoneId zone = settings.text("store.time-zone").map(ZoneId::of).orElse(ZoneId.of("America/Toronto"));
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.getDocumentInformation().setTitle("Purchase order " + po.number());
            doc.getDocumentInformation().setAuthor(store);
            PdfWriter w = new PdfWriter(doc);
            w.text(w.bold, 22, MARGIN, "PURCHASE ORDER");
            w.textRight(w.bold, 14, store);
            w.down(18);
            w.textRight(w.regular, 9, settings.text("store.support-email").orElse(""));
            w.down(28);

            w.label("Order number", po.number());
            w.label("Supplier", po.supplierName());
            w.label("Deliver to", po.locationName());
            if (po.expectedOn() != null) {
                w.label("Expected", DATE.format(po.expectedOn()));
            }
            w.label("Date", DATE.format((po.sentAt() == null ? po.createdAt() : po.sentAt()).atZone(zone)));
            if (po.note() != null) {
                w.label("Note", w.fit(po.note(), 360, 10));
            }
            w.down(12);

            boolean costs = po.costVisible();
            float[] cols = {MARGIN, MARGIN + 110, MARGIN + 330, MARGIN + 380};
            w.rule();
            w.down(14);
            w.text(w.bold, 9, cols[0], "SKU");
            w.text(w.bold, 9, cols[1], "Item");
            w.text(w.bold, 9, cols[2], "Qty");
            if (costs) {
                w.text(w.bold, 9, cols[3], "Unit cost");
                w.textRight(w.bold, 9, "Amount");
            }
            w.down(8);
            w.rule();
            w.down(16);
            int units = 0;
            for (PurchaseOrderLine line : po.lines()) {
                w.ensure(32);
                w.text(w.regular, 9, cols[0], w.fit(line.sku(), 105, 9));
                w.text(w.regular, 9, cols[1], w.fit(line.productName() + " / " + line.colourName() + " / " + line.sizeLabel(), 215, 9));
                w.text(w.regular, 9, cols[2], String.valueOf(line.quantityOrdered()));
                if (costs && line.unitCost() != null) {
                    w.text(w.regular, 9, cols[3], money(line.unitCost()));
                    w.textRight(w.regular, 9, money(line.unitCost().multiply(BigDecimal.valueOf(line.quantityOrdered()))));
                }
                units += line.quantityOrdered();
                w.down(16);
            }
            w.rule();
            w.down(18);
            w.total("Units", String.valueOf(units), false);
            if (costs && po.totalCost() != null) {
                w.total("Total (CAD)", money(po.totalCost()), true);
            }
            w.close();
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not build the purchase order PDF", e);
        }
    }

    private static String money(BigDecimal amount) {
        return "$" + amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
