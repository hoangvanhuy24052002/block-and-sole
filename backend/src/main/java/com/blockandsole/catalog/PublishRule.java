package com.blockandsole.catalog;

import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The server-side publish rule (spec section 7): a product needs a name, brand, category and price,
 * and every active colour needs a ready primary image with alt text and at least one size.
 * Also refused: a turned-off brand (the product would stay hidden) and "Coming soon" without a future
 * release date. Used by the seeder and the admin publish action.
 */
@Component
public class PublishRule {

    /** One missing item: which add-a-shoe step fixes it and, for colour items, which colour. */
    public record Item(String key, String step, Long colourwayId, String message) {
    }

    private final JdbcClient jdbc;

    public PublishRule(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Empty when the product may be published as Active; otherwise one message per missing item. */
    public List<String> missing(long productId) {
        return checklist(productId, false).stream().map(Item::message).toList();
    }

    /** Everything that blocks publishing; {@code comingSoon} also asks for a future release date. */
    public List<Item> checklist(long productId, boolean comingSoon) {
        List<Item> missing = new ArrayList<>();
        var product = jdbc.sql("""
                        SELECT p.name, b.name AS brand_name, b.active AS brand_active,
                               p.release_at IS NOT NULL AND p.release_at > now() AS future_release,
                               EXISTS (SELECT 1 FROM product_category pc JOIN category c ON c.id = pc.category_id
                                       WHERE pc.product_id = p.id AND c.active) AS has_category
                        FROM product p JOIN brand b ON b.id = p.brand_id WHERE p.id = :id
                        """)
                .param("id", productId)
                .query((rs, n) -> new ProductCheck(rs.getString("name"), rs.getString("brand_name"),
                        rs.getBoolean("brand_active"), rs.getBoolean("future_release"), rs.getBoolean("has_category")))
                .optional()
                .orElseThrow(() -> new IllegalArgumentException("No product " + productId));
        if (product.name().isBlank()) {
            missing.add(new Item("name", "basics", null, "Add a product name."));
        }
        if (!product.brandActive()) {
            missing.add(new Item("brand", "basics", null, "The brand " + product.brandName() + " is turned off. Turn it on or choose another brand."));
        }
        if (!product.hasCategory()) {
            missing.add(new Item("category", "details", null, "Choose at least one active category."));
        }
        if (comingSoon && !product.futureRelease()) {
            missing.add(new Item("release", "details", null, "\"Coming soon\" needs a release date in the future."));
        }

        List<ColourCheck> colours = jdbc.sql("""
                        SELECT c.id, c.name,
                               c.regular_price > 0 AS has_price,
                               EXISTS (SELECT 1 FROM product_image i
                                       WHERE i.colourway_id = c.id AND i.is_primary AND i.deleted_at IS NULL
                                         AND i.status = 'READY' AND COALESCE(TRIM(i.alt_text), '') <> '') AS has_primary,
                               EXISTS (SELECT 1 FROM product_variant v WHERE v.colourway_id = c.id AND v.active) AS has_size
                        FROM colourway c
                        WHERE c.product_id = :id AND c.active
                        ORDER BY c.position, c.id
                        """)
                .param("id", productId)
                .query((rs, n) -> new ColourCheck(rs.getLong(1), rs.getString(2), rs.getBoolean(3), rs.getBoolean(4),
                        rs.getBoolean(5)))
                .list();
        if (colours.isEmpty()) {
            missing.add(new Item("colour", "colours", null, "Add at least one active colour with a price."));
        }
        for (ColourCheck c : colours) {
            if (!c.hasPrice()) {
                missing.add(new Item("price", "colours", c.id(), c.name() + ": add a price."));
            }
            if (!c.hasPrimary()) {
                missing.add(new Item("image", "images", c.id(), c.name() + ": add a ready primary image with alt text."));
            }
            if (!c.hasSize()) {
                missing.add(new Item("size", "sizes", c.id(), c.name() + ": add at least one size."));
            }
        }
        return missing;
    }

    private record ProductCheck(String name, String brandName, boolean brandActive, boolean futureRelease,
                                boolean hasCategory) {
    }

    private record ColourCheck(long id, String name, boolean hasPrice, boolean hasPrimary, boolean hasSize) {
    }
}
