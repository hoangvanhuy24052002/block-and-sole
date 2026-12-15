package com.blockandsole.catalog;

import com.blockandsole.TestImages;
import com.blockandsole.catalog.ProductImageService.NewImage;
import java.awt.Color;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Builds catalogue rows for tests. Every call uses fresh slugs so tests never collide. */
@Component
public class CatalogueFixtures {

    private final JdbcClient jdbc;
    private final ProductImageService images;
    private final PublishRule publishRule;
    private final SearchTextIndexer indexer;
    private final CatalogueCache cache;

    CatalogueFixtures(JdbcClient jdbc, ProductImageService images, PublishRule publishRule, SearchTextIndexer indexer,
                      CatalogueCache cache) {
        this.jdbc = jdbc;
        this.images = images;
        this.publishRule = publishRule;
        this.indexer = indexer;
        this.cache = cache;
    }

    public static String unique(String base) {
        return base + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    public long brand(String slug, String name) {
        return jdbc.sql("INSERT INTO brand (slug, name) VALUES (:s, :n) RETURNING id")
                .param("s", slug).param("n", name).query(Long.class).single();
    }

    public long category(String path, String name) {
        String parent = path.contains("/") ? path.substring(0, path.lastIndexOf('/')) : null;
        String slug = path.substring(path.lastIndexOf('/') + 1);
        return jdbc.sql("""
                        INSERT INTO category (parent_id, slug, path, name)
                        VALUES ((SELECT id FROM category WHERE path = :parent), :slug, :path, :name)
                        ON CONFLICT (path) DO UPDATE SET name = EXCLUDED.name RETURNING id
                        """)
                .param("parent", parent).param("slug", slug).param("path", path).param("name", name)
                .query(Long.class).single();
    }

    public long product(String slug, String name, long brandId, String gender, long categoryId, String description) {
        long id = jdbc.sql("""
                        INSERT INTO product (slug, name, brand_id, gender, description, tax_category, release_at, material)
                        VALUES (:slug, :name, :brand, :gender, :description, 'FOOTWEAR_ADULT', now() - INTERVAL '5 days', 'Leather')
                        RETURNING id
                        """)
                .param("slug", slug).param("name", name).param("brand", brandId).param("gender", gender)
                .param("description", description).query(Long.class).single();
        jdbc.sql("INSERT INTO product_category (product_id, category_id) VALUES (:p, :c)")
                .param("p", id).param("c", categoryId).update();
        return id;
    }

    public long colourway(long productId, String name, String filterColour, String price, String salePrice, int position) {
        return jdbc.sql("""
                        INSERT INTO colourway (product_id, style_code, name, filter_colour, regular_price, sale_price, position)
                        VALUES (:p, :code, :name, :colour, :price, :sale, :position) RETURNING id
                        """)
                .param("p", productId).param("code", unique("SC").toUpperCase()).param("name", name)
                .param("colour", filterColour).param("price", new BigDecimal(price))
                .param("sale", salePrice == null ? null : new BigDecimal(salePrice)).param("position", position)
                .query(Long.class).single();
    }

    /** Adds US men's sizes 9, 10 and 11 with the given stock at a shipping warehouse. */
    public void sizes(long colourwayId, int stock9, int stock10, int stock11) {
        long location = jdbc.sql("""
                        INSERT INTO location (code, name, type, ships_online) VALUES ('WH-TEST', 'Test warehouse', 'WAREHOUSE', TRUE)
                        ON CONFLICT (code) DO UPDATE SET name = EXCLUDED.name RETURNING id
                        """).query(Long.class).single();
        int[] stocks = {stock9, stock10, stock11};
        String[] sizes = {"9", "10", "11"};
        for (int i = 0; i < 3; i++) {
            long variant = jdbc.sql("""
                            INSERT INTO product_variant (colourway_id, sku, size_label, size_system, size_sort)
                            VALUES (:c, :sku, :size, 'US_M', :sort) RETURNING id
                            """)
                    .param("c", colourwayId).param("sku", unique("SKU").toUpperCase()).param("size", sizes[i])
                    .param("sort", i + 1).query(Long.class).single();
            jdbc.sql("INSERT INTO inventory (variant_id, location_id, on_hand) VALUES (:v, :l, :q)")
                    .param("v", variant).param("l", location).param("q", stocks[i]).update();
        }
    }

    public long primaryImage(long colourwayId, Color colour) {
        return images.add(colourwayId, TestImages.png(1200, 1200, colour),
                new NewImage("MAIN", "Test shoe, side view", true, 0, "test", "test", null, true, "test"));
    }

    /** Same rule as the admin publish action: refuses unless {@link PublishRule} passes. */
    public void publish(long productId) {
        var missing = publishRule.missing(productId);
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Cannot publish: " + missing);
        }
        indexer.refresh(productId);
        jdbc.sql("UPDATE product SET status = 'ACTIVE', published_at = now() WHERE id = :id").param("id", productId).update();
        cache.evictAll();
    }
}
