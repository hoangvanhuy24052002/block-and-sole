package com.blockandsole.devseed;

import com.blockandsole.catalog.CatalogueCache;
import com.blockandsole.catalog.ProductImageService;
import com.blockandsole.catalog.ProductImageService.ExistingImage;
import com.blockandsole.catalog.ProductImageService.NewImage;
import com.blockandsole.catalog.PublishRule;
import com.blockandsole.catalog.SearchTextIndexer;
import com.blockandsole.shared.storage.ImageInspector;
import com.blockandsole.shared.storage.ImageRejectedException;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Development-only demo catalogue. Loads {@code seed/catalogue.json}, uploads matching files from
 * {@code seed-images/products/} through StorageService, and publishes each product that passes the
 * publish rule. Safe to run on every start: rows are matched by slug, style code and SKU, unchanged
 * image files are skipped, and stock already in the database is left alone.
 */
@Component
@ConditionalOnProperty(name = "app.seed.enabled", havingValue = "true")
class CatalogueSeeder {

    private static final Logger log = LoggerFactory.getLogger(CatalogueSeeder.class);
    static final String SEED_USER = "seed";
    static final String WAREHOUSE = "WH-ON-01";

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final ProductImageService images;
    private final PublishRule publishRule;
    private final SearchTextIndexer indexer;
    private final CatalogueCache cache;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Path imagesDir;

    CatalogueSeeder(JdbcClient jdbc, ObjectMapper json, ProductImageService images, PublishRule publishRule,
                    SearchTextIndexer indexer, CatalogueCache cache, TransactionTemplate tx, Clock clock,
                    SeedProperties properties) {
        this.jdbc = jdbc;
        this.json = json;
        this.images = images;
        this.publishRule = publishRule;
        this.indexer = indexer;
        this.cache = cache;
        this.tx = tx;
        this.clock = clock;
        this.imagesDir = Path.of(properties.imagesDir()).toAbsolutePath().normalize();
    }

    @EventListener(ApplicationReadyEvent.class)
    @org.springframework.core.annotation.Order(10)
    void onReady() {
        run();
    }

    SeedReport run() {
        SeedCatalogue seed = read();
        SeedReport report = new SeedReport();
        tx.executeWithoutResult(s -> {
            seedLocations();
            seed.brands().forEach(this::upsertBrand);
            seedCategories(seed.categories());
        });
        Map<String, Long> brandIds = ids("SELECT name AS k, id FROM brand");
        Map<String, Long> categoryIds = ids("SELECT path AS k, id FROM category");
        long warehouseId = jdbc.sql("SELECT id FROM location WHERE code = :c").param("c", WAREHOUSE).query(Long.class).single();

        for (SeedCatalogue.Product p : seed.products()) {
            // One transaction per product, so one bad image never rolls back the whole catalogue.
            tx.executeWithoutResult(s -> seedProduct(p, brandIds, categoryIds, warehouseId, report));
        }
        cache.evictAll();
        log.info("Demo catalogue: {} products ({} published, {} waiting for images); images {} added, {} unchanged, "
                        + "{} missing, {} rejected. Image folder: {}",
                seed.products().size(), report.published, report.drafts, report.imagesAdded, report.imagesUnchanged,
                report.imagesMissing, report.imagesRejected, imagesDir);
        return report;
    }

    private SeedCatalogue read() {
        try (InputStream in = new ClassPathResource("seed/catalogue.json").getInputStream()) {
            return json.readValue(in, SeedCatalogue.class);
        } catch (IOException | JacksonException e) {
            throw new IllegalStateException("Could not read seed/catalogue.json", e);
        }
    }

    private void seedLocations() {
        jdbc.sql("""
                INSERT INTO location (code, name, type, ships_online, city, province) VALUES
                    ('WH-ON-01', 'Mississauga distribution centre', 'WAREHOUSE', TRUE, 'Mississauga', 'ON'),
                    ('ST-TOR-01', 'Queen Street West', 'STORE', FALSE, 'Toronto', 'ON'),
                    ('ST-VAN-01', 'Granville Street', 'STORE', FALSE, 'Vancouver', 'BC')
                ON CONFLICT (code) DO NOTHING
                """).update();
    }

    private void upsertBrand(SeedCatalogue.Brand b) {
        jdbc.sql("""
                INSERT INTO brand (slug, name, description, featured) VALUES (:slug, :name, :description, :featured)
                ON CONFLICT (slug) DO UPDATE SET name = EXCLUDED.name, description = EXCLUDED.description,
                    featured = EXCLUDED.featured, updated_at = now()
                """)
                .param("slug", b.slug()).param("name", b.name()).param("description", b.description())
                .param("featured", b.featured()).update();
    }

    private void seedCategories(List<SeedCatalogue.Category> categories) {
        for (SeedCatalogue.Category c : categories) { // parents come before children in the file
            jdbc.sql("""
                    INSERT INTO category (parent_id, slug, path, name, name_fr, position)
                    VALUES ((SELECT id FROM category WHERE path = :parent), :slug, :path, :name, :nameFr, :position)
                    ON CONFLICT (path) DO UPDATE SET name = EXCLUDED.name, position = EXCLUDED.position,
                        name_fr = COALESCE(category.name_fr, EXCLUDED.name_fr), updated_at = now()
                    """)
                    .param("parent", c.parent()).param("slug", c.slug()).param("path", c.path())
                    .param("name", c.name()).param("nameFr", c.nameFr()).param("position", c.position()).update();
        }
    }

    private void seedProduct(SeedCatalogue.Product p, Map<String, Long> brandIds, Map<String, Long> categoryIds,
                             long warehouseId, SeedReport report) {
        Instant releaseAt = clock.instant().plus(Duration.ofDays(p.releaseInDays()));
        long productId = jdbc.sql("""
                        INSERT INTO product (slug, name, brand_id, gender, age_group, description, upper_material, material,
                            sole_material, closure, cushioning, activity, waterproof, fit_note, tags, release_at,
                            tax_category, featured)
                        VALUES (:slug, :name, :brand, :gender, :ageGroup, :description, :upper, :material, :sole, :closure,
                            :cushioning, :activity, :waterproof, :fit, :tags, :releaseAt, :tax, :featured)
                        ON CONFLICT (slug) DO UPDATE SET name = EXCLUDED.name, brand_id = EXCLUDED.brand_id,
                            gender = EXCLUDED.gender, age_group = EXCLUDED.age_group, description = EXCLUDED.description,
                            upper_material = EXCLUDED.upper_material, material = EXCLUDED.material,
                            sole_material = EXCLUDED.sole_material, closure = EXCLUDED.closure,
                            cushioning = EXCLUDED.cushioning, activity = EXCLUDED.activity,
                            waterproof = EXCLUDED.waterproof, fit_note = EXCLUDED.fit_note, tags = EXCLUDED.tags,
                            tax_category = EXCLUDED.tax_category, featured = EXCLUDED.featured, updated_at = now()
                        RETURNING id
                        """)
                .param("slug", p.slug()).param("name", p.name()).param("brand", brandIds.get(p.brand()))
                .param("gender", p.gender()).param("ageGroup", p.ageGroup()).param("description", p.description())
                .param("upper", p.upperMaterial()).param("material", p.material()).param("sole", p.soleMaterial())
                .param("closure", p.closure()).param("cushioning", p.cushioning()).param("activity", p.activity())
                .param("waterproof", p.waterproof()).param("fit", p.fitNote())
                .param("tags", p.tags().toArray(String[]::new))
                .param("releaseAt", Timestamp.from(releaseAt)).param("tax", p.taxCategory())
                .param("featured", p.feature())
                .query(Long.class).single();

        for (String path : p.categories()) {
            Long categoryId = categoryIds.get(path);
            if (categoryId == null) {
                throw new IllegalStateException("Unknown category " + path + " for " + p.slug());
            }
            jdbc.sql("INSERT INTO product_category (product_id, category_id) VALUES (:p, :c) ON CONFLICT DO NOTHING")
                    .param("p", productId).param("c", categoryId).update();
        }

        for (SeedCatalogue.Colourway c : p.colourways()) {
            long colourwayId = upsertColourway(productId, c);
            for (SeedCatalogue.Variant v : c.variants()) {
                long variantId = upsertVariant(colourwayId, v);
                jdbc.sql("""
                        WITH added AS (
                            INSERT INTO inventory (variant_id, location_id, on_hand) VALUES (:v, :l, :q)
                            ON CONFLICT (variant_id, location_id) DO NOTHING
                            RETURNING variant_id, location_id, on_hand)
                        INSERT INTO stock_movement (variant_id, location_id, on_hand_change, reason, reference)
                        SELECT variant_id, location_id, on_hand, 'OPENING_BALANCE', 'dev-seed' FROM added WHERE on_hand > 0
                        """).param("v", variantId).param("l", warehouseId).param("q", v.stock()).update();
            }
            for (SeedCatalogue.Image image : c.images()) {
                seedImage(colourwayId, image, report);
            }
        }

        indexer.refresh(productId);
        List<String> missing = publishRule.missing(productId);
        if (missing.isEmpty()) {
            String status = releaseAt.isAfter(clock.instant()) ? "COMING_SOON" : "ACTIVE";
            jdbc.sql("""
                    UPDATE product SET status = :status, published_at = COALESCE(published_at, now()), updated_at = now()
                    WHERE id = :id
                    """).param("status", status).param("id", productId).update();
            report.published++;
        } else {
            jdbc.sql("UPDATE product SET status = 'DRAFT', updated_at = now() WHERE id = :id").param("id", productId).update();
            report.drafts++;
            log.debug("{} stays in draft: missing {}", p.slug(), missing);
        }
    }

    private long upsertColourway(long productId, SeedCatalogue.Colourway c) {
        return jdbc.sql("""
                        INSERT INTO colourway (product_id, style_code, name, filter_colour, regular_price, sale_price,
                            cost_price, position)
                        VALUES (:product, :code, :name, :colour, :regular, :sale, :cost, :position)
                        ON CONFLICT (style_code) DO UPDATE SET name = EXCLUDED.name, filter_colour = EXCLUDED.filter_colour,
                            regular_price = EXCLUDED.regular_price, sale_price = EXCLUDED.sale_price,
                            cost_price = EXCLUDED.cost_price, position = EXCLUDED.position, updated_at = now()
                        RETURNING id
                        """)
                .param("product", productId).param("code", c.styleCode()).param("name", c.name())
                .param("colour", c.filterColour()).param("regular", new BigDecimal(c.regularPrice()))
                .param("sale", c.salePrice() == null ? null : new BigDecimal(c.salePrice()))
                .param("cost", new BigDecimal(c.costPrice())).param("position", c.position())
                .query(Long.class).single();
    }

    private long upsertVariant(long colourwayId, SeedCatalogue.Variant v) {
        return jdbc.sql("""
                        INSERT INTO product_variant (colourway_id, sku, size_label, size_system, size_sort, width, barcode,
                            weight_grams)
                        VALUES (:colourway, :sku, :size, :system, :sort, :width, :barcode, :weight)
                        ON CONFLICT (sku) DO UPDATE SET size_sort = EXCLUDED.size_sort, weight_grams = EXCLUDED.weight_grams,
                            updated_at = now()
                        RETURNING id
                        """)
                .param("colourway", colourwayId).param("sku", v.sku()).param("size", v.size())
                .param("system", v.sizeSystem()).param("sort", v.sizeSort()).param("width", v.width())
                .param("barcode", v.barcode()).param("weight", v.weightGrams())
                .query(Long.class).single();
    }

    private void seedImage(long colourwayId, SeedCatalogue.Image image, SeedReport report) {
        String source = "seed-images/products/" + image.file();
        Path file = imagesDir.resolve("products").resolve(image.file()).normalize();
        if (!file.startsWith(imagesDir) || !Files.isRegularFile(file)) {
            report.imagesMissing++;
            return;
        }
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file);
        } catch (IOException e) {
            log.warn("Could not read seed image {}", file, e);
            report.imagesMissing++;
            return;
        }
        String hash = ImageInspector.sha256Hex(bytes);
        ExistingImage existing = images.findBySource(colourwayId, source).orElse(null);
        if (existing != null && hash.equals(existing.uploadHash())) {
            report.imagesUnchanged++;
            return;
        }
        if (existing != null) {
            images.remove(existing.id()); // the file was regenerated: replace it
        }
        try {
            images.add(colourwayId, bytes, new NewImage(image.type(), image.alt(), image.primary(), image.position(),
                    source, "Original AI image owned by Block & Sole", null, true, SEED_USER));
            report.imagesAdded++;
        } catch (ImageRejectedException e) {
            log.warn("Seed image {} rejected: {}", image.file(), e.getMessage());
            report.imagesRejected++;
        }
    }

    private Map<String, Long> ids(String sql) {
        Map<String, Long> out = new HashMap<>();
        jdbc.sql(sql).query((rs, n) -> out.put(rs.getString("k"), rs.getLong("id"))).list();
        return out;
    }

    static final class SeedReport {
        int published;
        int drafts;
        int imagesAdded;
        int imagesUnchanged;
        int imagesMissing;
        int imagesRejected;
    }
}
