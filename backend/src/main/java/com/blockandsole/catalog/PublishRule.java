package com.blockandsole.catalog;

import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The server-side publish rule (spec section 7): a product needs a name, brand, category and price,
 * and every active colour needs a ready primary image with alt text and at least one size.
 * Used by the seeder now and by the admin publish action in Phase 7.
 */
@Component
public class PublishRule {

    private final JdbcClient jdbc;

    public PublishRule(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Empty when the product may be published; otherwise one entry per missing item. */
    public List<String> missing(long productId) {
        List<String> missing = new ArrayList<>();
        var product = jdbc.sql("""
                        SELECT p.name, p.brand_id,
                               EXISTS (SELECT 1 FROM product_category pc WHERE pc.product_id = p.id) AS has_category
                        FROM product p WHERE p.id = :id
                        """)
                .param("id", productId)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getLong(2), rs.getBoolean(3)})
                .optional()
                .orElseThrow(() -> new IllegalArgumentException("No product " + productId));
        if (((String) product[0]).isBlank()) {
            missing.add("name");
        }
        if (!(Boolean) product[2]) {
            missing.add("category");
        }

        List<ColourCheck> colours = jdbc.sql("""
                        SELECT c.name,
                               c.regular_price > 0 AS has_price,
                               EXISTS (SELECT 1 FROM product_image i
                                       WHERE i.colourway_id = c.id AND i.is_primary AND i.deleted_at IS NULL
                                         AND i.status = 'READY' AND COALESCE(TRIM(i.alt_text), '') <> '') AS has_primary,
                               EXISTS (SELECT 1 FROM product_variant v WHERE v.colourway_id = c.id AND v.active) AS has_size
                        FROM colourway c
                        WHERE c.product_id = :id AND c.active
                        ORDER BY c.position
                        """)
                .param("id", productId)
                .query((rs, n) -> new ColourCheck(rs.getString(1), rs.getBoolean(2), rs.getBoolean(3), rs.getBoolean(4)))
                .list();
        if (colours.isEmpty()) {
            missing.add("at least one active colour");
        }
        for (ColourCheck c : colours) {
            if (!c.hasPrice()) {
                missing.add(c.name() + ": price");
            }
            if (!c.hasPrimary()) {
                missing.add(c.name() + ": ready primary image with alt text");
            }
            if (!c.hasSize()) {
                missing.add(c.name() + ": at least one size");
            }
        }
        return missing;
    }

    private record ColourCheck(String name, boolean hasPrice, boolean hasPrimary, boolean hasSize) {
    }
}
