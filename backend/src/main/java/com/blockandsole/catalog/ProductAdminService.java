package com.blockandsole.catalog;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.catalog.ProductAdminApi.AdminColourway;
import com.blockandsole.catalog.ProductAdminApi.AdminImage;
import com.blockandsole.catalog.ProductAdminApi.AdminProduct;
import com.blockandsole.catalog.ProductAdminApi.AdminVariant;
import com.blockandsole.catalog.ProductAdminApi.ProductFr;
import com.blockandsole.catalog.ProductAdminApi.ProductInput;
import com.blockandsole.catalog.ProductAdminApi.ProductPage;
import com.blockandsole.catalog.ProductAdminApi.ProductRow;
import com.blockandsole.catalog.ProductAdminApi.StockLevel;
import com.blockandsole.catalog.PublishRule.Item;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin product management (spec sections 7 and 14): the product list, the editor's view of a product,
 * create and edit (the add-a-shoe flow saves each step as a draft), publish and status changes, duplicate
 * and delete. Every change checks the version the admin loaded, is audited and clears the catalogue caches.
 * A live product must keep meeting the publish rules: an edit that would break them is refused.
 */
@Service
public class ProductAdminService {

    static final Set<String> LIVE = Set.of("ACTIVE", "COMING_SOON");

    /** What the signed-in admin may see and change beyond {@code product.manage}. */
    public record Access(boolean costView, boolean pricingManage) {
    }

    /** The product fields kept in the audit log. */
    record ProductSnapshot(String name, String slug, long brandId, String gender, String ageGroup, String taxCategory,
                           List<Long> categoryIds, String description, String upperMaterial, String material,
                           String soleMaterial, String closure, String cushioning, String activity, boolean waterproof,
                           String fitNote, List<String> tags, Instant releaseAt, String seoTitle, String seoDescription,
                           boolean featured) {
    }

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final CatalogueCache cache;
    private final SearchTextIndexer indexer;
    private final PublishRule publishRule;
    private final ImageUrls imageUrls;
    private final ProductAdminSupport support;
    private final Clock clock;

    public ProductAdminService(JdbcClient jdbc, AuditService audit, CatalogueCache cache, SearchTextIndexer indexer,
                               PublishRule publishRule, ImageUrls imageUrls, ProductAdminSupport support, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.cache = cache;
        this.indexer = indexer;
        this.publishRule = publishRule;
        this.imageUrls = imageUrls;
        this.support = support;
        this.clock = clock;
    }

    // --- list -----------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public ProductPage list(String q, String status, Long brandId, int page, int pageSize) {
        int p = Math.max(1, page);
        int size = Math.min(100, Math.max(1, pageSize));
        List<String> where = new ArrayList<>();
        Map<String, Object> params = new LinkedHashMap<>();
        if (q != null && !q.isBlank()) {
            where.add("(lower(p.name) LIKE :q OR p.slug LIKE :q OR EXISTS (SELECT 1 FROM colourway c WHERE c.product_id = p.id AND lower(c.style_code) LIKE :q))");
            params.put("q", "%" + BrandAdminService.escapeLike(q.trim().toLowerCase(Locale.ROOT)) + "%");
        }
        if (status != null && !status.isBlank()) {
            if (!Set.of("DRAFT", "COMING_SOON", "ACTIVE", "DISCONTINUED", "ARCHIVED").contains(status)) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Unknown status.");
            }
            where.add("p.status = :status");
            params.put("status", status);
        }
        if (brandId != null) {
            where.add("p.brand_id = :brand");
            params.put("brand", brandId);
        }
        String filter = where.isEmpty() ? "TRUE" : String.join(" AND ", where);
        String sql = """
                SELECT p.id, p.slug, p.name, p.brand_id, b.name AS brand_name, p.status, p.version, p.updated_at,
                       (SELECT count(*) FROM colourway c WHERE c.product_id = p.id) AS colour_count,
                       (SELECT count(*) FROM product_variant v JOIN colourway c ON c.id = v.colourway_id
                         WHERE c.product_id = p.id) AS size_count,
                       (SELECT min(c.regular_price) FROM colourway c WHERE c.product_id = p.id) AS min_price,
                       (SELECT max(c.regular_price) FROM colourway c WHERE c.product_id = p.id) AS max_price,
                       (SELECT COALESCE(sum(i.on_hand), 0) FROM inventory i JOIN product_variant v ON v.id = i.variant_id
                         JOIN colourway c ON c.id = v.colourway_id WHERE c.product_id = p.id) AS on_hand,
                       (SELECT count(*) FROM colourway c WHERE c.product_id = p.id AND c.active AND NOT EXISTS (
                            SELECT 1 FROM product_image i WHERE i.colourway_id = c.id AND i.is_primary AND i.deleted_at IS NULL
                              AND i.status = 'READY' AND COALESCE(TRIM(i.alt_text), '') <> '')) AS image_issues,
                       th.storage_provider AS th_provider, th.storage_key AS th_key, th.url AS th_url, th.width AS th_width
                FROM product p
                JOIN brand b ON b.id = p.brand_id
                LEFT JOIN LATERAL (
                    SELECT i.storage_provider, i.storage_key, i.url, i.width FROM colourway c
                    JOIN product_image i ON i.colourway_id = c.id AND i.is_primary AND i.deleted_at IS NULL AND i.status = 'READY'
                    WHERE c.product_id = p.id ORDER BY c.active DESC, c.position, c.id LIMIT 1) th ON TRUE
                WHERE %s
                ORDER BY p.updated_at DESC, p.id DESC
                LIMIT :limit OFFSET :offset
                """.formatted(filter);
        var listQuery = jdbc.sql(sql).params(params).param("limit", size).param("offset", (long) (p - 1) * size);
        var countQuery = jdbc.sql("SELECT count(*) FROM product p WHERE " + filter).params(params);
        List<ProductRow> rows = listQuery.query((rs, n) -> new ProductRow(rs.getLong("id"), rs.getString("slug"),
                rs.getString("name"), rs.getLong("brand_id"), rs.getString("brand_name"), rs.getString("status"),
                rs.getInt("colour_count"), rs.getInt("size_count"), rs.getBigDecimal("min_price"), rs.getBigDecimal("max_price"),
                rs.getLong("on_hand"),
                rs.getString("th_key") == null ? null
                        : imageUrls.thumbnail(rs.getString("th_provider"), rs.getString("th_key"), rs.getString("th_url"),
                                (Integer) rs.getObject("th_width")),
                rs.getInt("image_issues"), rs.getLong("version"), rs.getTimestamp("updated_at").toInstant())).list();
        return new ProductPage(rows, p, size, countQuery.query(Long.class).single());
    }

    // --- one product ----------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public AdminProduct get(long id, Access access) {
        var base = jdbc.sql("""
                        SELECT p.*, b.name AS brand_name, b.active AS brand_active FROM product p
                        JOIN brand b ON b.id = p.brand_id WHERE p.id = :id
                        """)
                .param("id", id)
                .query((rs, n) -> new BaseRow(rs))
                .optional().orElseThrow(() -> ApiException.notFound("Product"));
        List<Long> categoryIds = categoryIds(id);

        Map<Long, List<AdminImage>> images = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT i.* FROM product_image i JOIN colourway c ON c.id = i.colourway_id
                        WHERE c.product_id = :id AND i.deleted_at IS NULL ORDER BY i.position, i.id
                        """)
                .param("id", id)
                .query((rs, n) -> {
                    images.computeIfAbsent(rs.getLong("colourway_id"), k -> new ArrayList<>()).add(image(rs));
                    return null;
                }).list();

        Map<Long, List<StockLevel>> stock = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT i.variant_id, i.location_id, i.on_hand, i.reserved FROM inventory i
                        JOIN product_variant v ON v.id = i.variant_id JOIN colourway c ON c.id = v.colourway_id
                        WHERE c.product_id = :id ORDER BY i.location_id
                        """)
                .param("id", id)
                .query((rs, n) -> {
                    stock.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                            .add(new StockLevel(rs.getLong(2), rs.getInt(3), rs.getInt(4)));
                    return null;
                }).list();

        Map<Long, List<AdminVariant>> variants = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT v.* FROM product_variant v JOIN colourway c ON c.id = v.colourway_id
                        WHERE c.product_id = :id ORDER BY v.size_system, v.size_sort, v.width, v.id
                        """)
                .param("id", id)
                .query((rs, n) -> {
                    long variantId = rs.getLong("id");
                    variants.computeIfAbsent(rs.getLong("colourway_id"), k -> new ArrayList<>())
                            .add(new AdminVariant(variantId, rs.getString("sku"), rs.getString("size_label"),
                                    rs.getString("size_system"), rs.getInt("size_sort"), rs.getString("width"),
                                    rs.getString("barcode"), (Integer) rs.getObject("weight_grams"), rs.getBoolean("active"),
                                    stock.getOrDefault(variantId, List.of()), rs.getLong("version")));
                    return null;
                }).list();

        List<AdminColourway> colourways = jdbc.sql("SELECT * FROM colourway WHERE product_id = :id ORDER BY position, id")
                .param("id", id)
                .query((rs, n) -> {
                    long cid = rs.getLong("id");
                    return new AdminColourway(cid, rs.getString("style_code"), rs.getString("name"),
                            rs.getString("filter_colour"), rs.getBigDecimal("regular_price"), rs.getBigDecimal("sale_price"),
                            instant(rs, "sale_starts_at"), instant(rs, "sale_ends_at"),
                            access.costView() ? rs.getBigDecimal("cost_price") : null,
                            rs.getInt("position"), rs.getBoolean("active"), images.getOrDefault(cid, List.of()),
                            variants.getOrDefault(cid, List.of()), rs.getLong("version"));
                }).list();

        List<Item> checklist = publishRule.checklist(id, false);
        return new AdminProduct(id, base.slug, base.name, base.brandId, base.brandName, base.brandActive, base.gender,
                base.ageGroup, base.taxCategory, categoryIds, base.description, base.upperMaterial, base.material,
                base.soleMaterial, base.closure, base.cushioning, base.activity, base.waterproof, base.fitNote, base.tags,
                base.releaseAt, base.seoTitle, base.seoDescription, base.featured, base.status, base.publishedAt,
                colourways, checklist, deletable(id, base.publishedAt), base.version, base.updatedAt, french(id));
    }

    /** The product's French text, empty strings as null. */
    private ProductFr french(long id) {
        return jdbc.sql("SELECT description_fr, fit_note_fr, seo_title_fr, seo_description_fr FROM product WHERE id = :id")
                .param("id", id)
                .query((rs, n) -> new ProductFr(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)))
                .single();
    }

    /** Saves the French; plain text only, like the English. Left out of the input, the French stays as it was. */
    private void saveFrench(long id, ProductFr fr) {
        if (fr == null) {
            return;
        }
        for (String text : java.util.Arrays.asList(fr.description(), fr.fitNote(), fr.seoTitle(), fr.seoDescription())) {
            if (text != null && (text.contains("<") || text.contains(">"))) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.",
                        List.of(new FieldErrorDto("fr.description", "INVALID", "Use plain text without < or >.")));
            }
        }
        jdbc.sql("""
                        UPDATE product SET description_fr = :d, fit_note_fr = :f, seo_title_fr = :t, seo_description_fr = :s
                        WHERE id = :id
                        """)
                .param("d", clean(fr.description())).param("f", clean(fr.fitNote())).param("t", clean(fr.seoTitle()))
                .param("s", clean(fr.seoDescription())).param("id", id).update();
    }

    // --- create and edit ------------------------------------------------------------------------

    @Transactional
    public long create(ProductInput in, long actorId) {
        ProductSnapshot after = snapshot(in, null);
        validate(after);
        String slug = blank(in.slug()) ? uniqueSlug(slugify(after.name()), null) : in.slug();
        checkSlugFree(slug, null);
        Timestamp now = Timestamp.from(clock.instant());
        long id = jdbc.sql("""
                        INSERT INTO product (slug, name, brand_id, gender, age_group, tax_category, description, upper_material,
                            material, sole_material, closure, cushioning, activity, waterproof, fit_note, tags, release_at,
                            seo_title, seo_description, featured, status, created_at, updated_at)
                        VALUES (:slug, :name, :brand, :gender, :age, :tax, :description, :upper, :material, :sole, :closure,
                            :cushioning, :activity, :waterproof, :fit, CAST(:tags AS TEXT[]), :release, :seoTitle,
                            :seoDescription, :featured, 'DRAFT', :now, :now)
                        RETURNING id
                        """)
                .params(fields(after)).param("slug", slug).param("now", now)
                .query(Long.class).single();
        saveFrench(id, in.fr());
        replaceCategories(id, after.categoryIds());
        indexer.refresh(id);
        audit.record(actorId, new Change("product.create", "product", id, "Created product " + after.name(), null,
                withSlug(after, slug)));
        cache.evictAll();
        return id;
    }

    @Transactional
    public long update(long id, ProductInput in, long actorId) {
        if (in.version() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.",
                    List.of(new FieldErrorDto("version", "NotNull", "The version you loaded is required.")));
        }
        Locked locked = lock(id, in.version());
        ProductSnapshot before = currentSnapshot(id);
        String slug = blank(in.slug()) ? before.slug() : in.slug();
        ProductSnapshot after = snapshot(in, slug);
        validate(after);
        checkSlugFree(slug, id);
        jdbc.sql("""
                        UPDATE product SET slug = :slug, name = :name, brand_id = :brand, gender = :gender, age_group = :age,
                            tax_category = :tax, description = :description, upper_material = :upper, material = :material,
                            sole_material = :sole, closure = :closure, cushioning = :cushioning, activity = :activity,
                            waterproof = :waterproof, fit_note = :fit, tags = CAST(:tags AS TEXT[]), release_at = :release,
                            seo_title = :seoTitle, seo_description = :seoDescription, featured = :featured,
                            version = version + 1, updated_at = :now
                        WHERE id = :id
                        """)
                .params(fields(after)).param("slug", slug).param("now", Timestamp.from(clock.instant())).param("id", id)
                .update();
        ProductFr frBefore = french(id);
        saveFrench(id, in.fr());
        ProductFr frAfter = french(id);
        replaceCategories(id, after.categoryIds());
        support.guardLive(id, locked.status());
        indexer.refresh(id);
        if (!before.equals(after)) {
            audit.record(actorId, new Change("product.update", "product", id, "Edited product " + after.name(), before, after));
        }
        if (!frBefore.equals(frAfter)) {
            audit.record(actorId, new Change("product.update", "product", id, "Edited the French of " + after.name(),
                    frBefore, frAfter));
        }
        cache.evictAll();
        return id;
    }

    /** Publish (Active or Coming soon, checked against the publish rules), unpublish, discontinue or archive. */
    @Transactional
    public long changeStatus(long id, String status, long version, long actorId) {
        Locked locked = lock(id, version);
        if (locked.status().equals(status)) {
            return id;
        }
        if (LIVE.contains(status)) {
            List<Item> missing = publishRule.checklist(id, "COMING_SOON".equals(status));
            if (!missing.isEmpty()) {
                throw new ApiException(ErrorCode.PUBLISH_BLOCKED, "This product cannot be published yet.",
                        missing.stream().map(i -> new FieldErrorDto(i.step(), i.key(), i.message())).toList());
            }
        }
        jdbc.sql("""
                        UPDATE product SET status = :status,
                            published_at = CASE WHEN :live THEN COALESCE(published_at, :now) ELSE published_at END,
                            version = version + 1, updated_at = :now
                        WHERE id = :id
                        """)
                .param("status", status).param("live", LIVE.contains(status))
                .param("now", Timestamp.from(clock.instant())).param("id", id).update();
        audit.record(actorId, new Change("product.status", "product", id,
                "Changed " + locked.name() + " from " + label(locked.status()) + " to " + label(status),
                Map.of("status", locked.status()), Map.of("status", status)));
        cache.evictAll();
        return id;
    }

    /**
     * Copies a product as a new draft: details, categories, colours (style codes get a {@code -C2}-style suffix) and
     * sizes (new SKUs). Images, barcodes and stock are not copied: the copy needs its own photos before publishing.
     */
    @Transactional
    public long duplicate(long id, long actorId) {
        ProductSnapshot source = currentSnapshot(id);
        String name = truncate(source.name() + " (copy)", 160);
        String slug = uniqueSlug(truncate(source.slug(), 150) + "-copy", null);
        Timestamp now = Timestamp.from(clock.instant());
        long copyId = jdbc.sql("""
                        INSERT INTO product (slug, name, brand_id, gender, age_group, tax_category, description, upper_material,
                            material, sole_material, closure, cushioning, activity, waterproof, fit_note, tags, release_at,
                            seo_title, seo_description, featured, status, created_at, updated_at,
                            description_fr, fit_note_fr, seo_title_fr, seo_description_fr)
                        SELECT :slug, :name, brand_id, gender, age_group, tax_category, description, upper_material,
                            material, sole_material, closure, cushioning, activity, waterproof, fit_note, tags, release_at,
                            seo_title, seo_description, FALSE, 'DRAFT', :now, :now,
                            description_fr, fit_note_fr, seo_title_fr, seo_description_fr
                        FROM product WHERE id = :id
                        RETURNING id
                        """)
                .param("slug", slug).param("name", name).param("now", now).param("id", id)
                .query(Long.class).single();
        jdbc.sql("INSERT INTO product_category (product_id, category_id) SELECT :copy, category_id FROM product_category WHERE product_id = :id")
                .param("copy", copyId).param("id", id).update();

        List<Object[]> colours = jdbc.sql("SELECT id, style_code FROM colourway WHERE product_id = :id ORDER BY position, id")
                .param("id", id).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)}).list();
        for (Object[] colour : colours) {
            String code = support.uniqueStyleCode((String) colour[1]);
            long newColour = jdbc.sql("""
                            INSERT INTO colourway (product_id, style_code, name, filter_colour, currency, regular_price, sale_price,
                                sale_starts_at, sale_ends_at, cost_price, position, active, created_at, updated_at)
                            SELECT :product, :code, name, filter_colour, currency, regular_price, sale_price, sale_starts_at,
                                sale_ends_at, cost_price, position, active, :now, :now
                            FROM colourway WHERE id = :id RETURNING id
                            """)
                    .param("product", copyId).param("code", code).param("now", now).param("id", colour[0])
                    .query(Long.class).single();
            List<Object[]> sizes = jdbc.sql("SELECT size_label, size_system, size_sort, width, weight_grams, active FROM product_variant WHERE colourway_id = :id")
                    .param("id", colour[0])
                    .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getInt(3), rs.getString(4),
                            rs.getObject(5), rs.getBoolean(6)})
                    .list();
            for (Object[] s : sizes) {
                jdbc.sql("""
                                INSERT INTO product_variant (colourway_id, sku, size_label, size_system, size_sort, width,
                                    weight_grams, active, created_at, updated_at)
                                VALUES (:colour, :sku, :label, :system, :sort, :width, :weight, :active, :now, :now)
                                """)
                        .param("colour", newColour).param("sku", support.sku(code, (String) s[0], (String) s[3]))
                        .param("label", s[0]).param("system", s[1]).param("sort", s[2]).param("width", s[3])
                        .param("weight", s[4]).param("active", s[5]).param("now", now)
                        .update();
            }
        }
        indexer.refresh(copyId);
        audit.record(actorId, new Change("product.duplicate", "product", copyId,
                "Duplicated " + source.name() + " as a new draft", Map.of("sourceProductId", id), withSlug(source, slug)));
        return copyId;
    }

    /**
     * Deletes a product that was never published and never had stock. Anything else is archived instead,
     * so orders, reviews and stock history keep pointing at a real product.
     */
    @Transactional
    public void delete(long id, long version, long actorId) {
        Locked locked = lock(id, version);
        Instant publishedAt = jdbc.sql("SELECT published_at FROM product WHERE id = :id").param("id", id)
                .query((rs, n) -> Optional.ofNullable(instant(rs, "published_at"))).single().orElse(null);
        if (!deletable(id, publishedAt)) {
            throw new ApiException(ErrorCode.IN_USE,
                    "This product has been published, sold or stocked, so it can only be archived.");
        }
        ProductSnapshot before = currentSnapshot(id);
        List<String> keys = jdbc.sql("""
                        SELECT i.storage_key FROM product_image i JOIN colourway c ON c.id = i.colourway_id
                        WHERE c.product_id = :id AND i.file_removed_at IS NULL
                        """)
                .param("id", id).query(String.class).list();
        jdbc.sql("""
                        DELETE FROM inventory WHERE on_hand = 0 AND reserved = 0 AND variant_id IN (
                            SELECT v.id FROM product_variant v JOIN colourway c ON c.id = v.colourway_id WHERE c.product_id = :id)
                        """)
                .param("id", id).update();
        jdbc.sql("DELETE FROM product WHERE id = :id").param("id", id).update();
        support.deleteFilesAfterCommit(keys);
        audit.record(actorId, new Change("product.delete", "product", id, "Deleted draft " + locked.name(), before, null));
        cache.evictAll();
    }

    // ---------------------------------------------------------------------------------------------

    record Locked(String name, String status) {
    }

    /** Locks the product row and checks the version the admin loaded. */
    Locked lock(long id, long version) {
        var row = jdbc.sql("SELECT name, status, version FROM product WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query((rs, n) -> new Object[] {new Locked(rs.getString(1), rs.getString(2)), rs.getLong(3)})
                .optional().orElseThrow(() -> ApiException.notFound("Product"));
        if ((long) row[1] != version) {
            throw BrandAdminService.stale();
        }
        return (Locked) row[0];
    }

    private boolean deletable(long id, Instant publishedAt) {
        if (publishedAt != null) {
            return false;
        }
        return jdbc.sql("""
                        SELECT NOT EXISTS (SELECT 1 FROM product_variant v JOIN colourway c ON c.id = v.colourway_id
                                           WHERE c.product_id = :id AND (
                                               EXISTS (SELECT 1 FROM stock_movement m WHERE m.variant_id = v.id)
                                               OR EXISTS (SELECT 1 FROM stock_reservation r WHERE r.variant_id = v.id)
                                               OR EXISTS (SELECT 1 FROM order_item o WHERE o.variant_id = v.id OR o.sku = v.sku)))
                        """)
                .param("id", id).query(Boolean.class).single();
    }

    private ProductSnapshot currentSnapshot(long id) {
        List<Long> categories = categoryIds(id);
        return jdbc.sql("SELECT * FROM product WHERE id = :id").param("id", id)
                .query((rs, n) -> new ProductSnapshot(rs.getString("name"), rs.getString("slug"), rs.getLong("brand_id"),
                        rs.getString("gender"), rs.getString("age_group"), rs.getString("tax_category"), categories,
                        rs.getString("description"), rs.getString("upper_material"), rs.getString("material"),
                        rs.getString("sole_material"), rs.getString("closure"), rs.getString("cushioning"),
                        rs.getString("activity"), rs.getBoolean("waterproof"), rs.getString("fit_note"), tags(rs),
                        instant(rs, "release_at"), rs.getString("seo_title"), rs.getString("seo_description"),
                        rs.getBoolean("featured")))
                .optional().orElseThrow(() -> ApiException.notFound("Product"));
    }

    private List<Long> categoryIds(long id) {
        return jdbc.sql("SELECT category_id FROM product_category WHERE product_id = :id ORDER BY category_id")
                .param("id", id).query(Long.class).list();
    }

    private static ProductSnapshot snapshot(ProductInput in, String slug) {
        List<Long> categories = in.categoryIds() == null ? List.of() : in.categoryIds().stream().distinct().sorted().toList();
        List<String> tags = in.tags() == null ? List.of()
                : in.tags().stream().map(t -> t.trim().toLowerCase(Locale.ROOT)).filter(t -> !t.isEmpty()).distinct().toList();
        return new ProductSnapshot(in.name().trim(), slug, in.brandId(), in.gender(), "KIDS".equals(in.gender()) ? in.ageGroup() : null,
                in.taxCategory(), categories, in.description() == null ? "" : in.description().trim(), clean(in.upperMaterial()),
                clean(in.material()), clean(in.soleMaterial()), clean(in.closure()), clean(in.cushioning()),
                clean(in.activity()), in.waterproof(), clean(in.fitNote()), tags, in.releaseAt(), clean(in.seoTitle()),
                clean(in.seoDescription()), in.featured());
    }

    private static ProductSnapshot withSlug(ProductSnapshot s, String slug) {
        return new ProductSnapshot(s.name(), slug, s.brandId(), s.gender(), s.ageGroup(), s.taxCategory(), s.categoryIds(),
                s.description(), s.upperMaterial(), s.material(), s.soleMaterial(), s.closure(), s.cushioning(),
                s.activity(), s.waterproof(), s.fitNote(), s.tags(), s.releaseAt(), s.seoTitle(), s.seoDescription(),
                s.featured());
    }

    private void validate(ProductSnapshot s) {
        List<FieldErrorDto> errors = new ArrayList<>();
        boolean brandExists = jdbc.sql("SELECT EXISTS (SELECT 1 FROM brand WHERE id = :id)").param("id", s.brandId())
                .query(Boolean.class).single();
        if (!brandExists) {
            errors.add(new FieldErrorDto("brandId", "NotFound", "Choose a brand from the list."));
        }
        if ("KIDS".equals(s.gender()) && s.ageGroup() == null) {
            errors.add(new FieldErrorDto("ageGroup", "NotNull", "Choose an age group for kids' products."));
        }
        if (!s.categoryIds().isEmpty()) {
            long found = jdbc.sql("SELECT count(*) FROM category WHERE id IN (:ids)").param("ids", s.categoryIds())
                    .query(Long.class).single();
            if (found != s.categoryIds().size()) {
                errors.add(new FieldErrorDto("categoryIds", "NotFound", "One of the categories no longer exists."));
            }
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.", errors);
        }
    }

    private void checkSlugFree(String slug, Long exceptId) {
        boolean taken = jdbc.sql("SELECT EXISTS (SELECT 1 FROM product WHERE slug = :s AND id IS DISTINCT FROM CAST(:id AS BIGINT))")
                .param("s", slug).param("id", exceptId).query(Boolean.class).single();
        if (taken) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.",
                    List.of(new FieldErrorDto("slug", "Taken", "Another product already uses this web address.")));
        }
    }

    private String uniqueSlug(String base, Long exceptId) {
        String root = base.isEmpty() ? "product" : base;
        String candidate = root;
        for (int n = 2; ; n++) {
            boolean taken = jdbc.sql("SELECT EXISTS (SELECT 1 FROM product WHERE slug = :s AND id IS DISTINCT FROM CAST(:id AS BIGINT))")
                    .param("s", candidate).param("id", exceptId).query(Boolean.class).single();
            if (!taken) {
                return candidate;
            }
            candidate = root + "-" + n;
        }
    }

    private void replaceCategories(long id, List<Long> categoryIds) {
        jdbc.sql("DELETE FROM product_category WHERE product_id = :id").param("id", id).update();
        for (Long category : categoryIds) {
            jdbc.sql("INSERT INTO product_category (product_id, category_id) VALUES (:p, :c)")
                    .param("p", id).param("c", category).update();
        }
    }

    private static Map<String, Object> fields(ProductSnapshot s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", s.name());
        m.put("brand", s.brandId());
        m.put("gender", s.gender());
        m.put("age", s.ageGroup());
        m.put("tax", s.taxCategory());
        m.put("description", s.description());
        m.put("upper", s.upperMaterial());
        m.put("material", s.material());
        m.put("sole", s.soleMaterial());
        m.put("closure", s.closure());
        m.put("cushioning", s.cushioning());
        m.put("activity", s.activity());
        m.put("waterproof", s.waterproof());
        m.put("fit", s.fitNote());
        m.put("tags", "{" + String.join(",", s.tags().stream().map(t -> '"' + t.replace("\\", "\\\\").replace("\"", "\\\"") + '"').toList()) + "}");
        m.put("release", s.releaseAt() == null ? null : Timestamp.from(s.releaseAt()));
        m.put("seoTitle", s.seoTitle());
        m.put("seoDescription", s.seoDescription());
        m.put("featured", s.featured());
        return m;
    }

    static String slugify(String text) {
        String ascii = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        String slug = ascii.toLowerCase(Locale.ROOT).replace("&", " and ").replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        slug = truncate(slug, 150).replaceAll("-+$", "");
        return slug;
    }

    private static String label(String status) {
        return switch (status) {
            case "COMING_SOON" -> "Coming soon";
            case "ACTIVE" -> "Active";
            case "DISCONTINUED" -> "Discontinued";
            case "ARCHIVED" -> "Archived";
            default -> "Draft";
        };
    }

    private AdminImage image(ResultSet rs) throws SQLException {
        String provider = rs.getString("storage_provider");
        String key = rs.getString("storage_key");
        String saved = rs.getString("url");
        Integer width = (Integer) rs.getObject("width");
        return new AdminImage(rs.getLong("id"), rs.getString("image_type"), imageUrls.original(provider, key, saved),
                imageUrls.thumbnail(provider, key, saved, width), rs.getString("alt_text"), rs.getInt("position"),
                rs.getBoolean("is_primary"), width, (Integer) rs.getObject("height"), (Long) rs.getObject("file_size"),
                rs.getString("format"), rs.getString("status"), rs.getString("failure_reason"), rs.getString("source"),
                rs.getString("licence"), rs.getString("credit"), rs.getBoolean("illustrative"), rs.getLong("version"));
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    private static List<String> tags(ResultSet rs) throws SQLException {
        Array array = rs.getArray("tags");
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }

    static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    static String clean(String s) {
        return blank(s) ? null : s.trim();
    }

    static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    /** The product columns the editor needs, read once. */
    private static final class BaseRow {
        final String slug, name, brandName, gender, ageGroup, taxCategory, description, upperMaterial, material,
                soleMaterial, closure, cushioning, activity, fitNote, seoTitle, seoDescription, status;
        final long brandId, version;
        final boolean brandActive, waterproof, featured;
        final List<String> tags;
        final Instant releaseAt, publishedAt, updatedAt;

        BaseRow(ResultSet rs) throws SQLException {
            slug = rs.getString("slug");
            name = rs.getString("name");
            brandId = rs.getLong("brand_id");
            brandName = rs.getString("brand_name");
            brandActive = rs.getBoolean("brand_active");
            gender = rs.getString("gender");
            ageGroup = rs.getString("age_group");
            taxCategory = rs.getString("tax_category");
            description = rs.getString("description");
            upperMaterial = rs.getString("upper_material");
            material = rs.getString("material");
            soleMaterial = rs.getString("sole_material");
            closure = rs.getString("closure");
            cushioning = rs.getString("cushioning");
            activity = rs.getString("activity");
            waterproof = rs.getBoolean("waterproof");
            fitNote = rs.getString("fit_note");
            tags = ProductAdminService.tags(rs);
            releaseAt = instant(rs, "release_at");
            seoTitle = rs.getString("seo_title");
            seoDescription = rs.getString("seo_description");
            featured = rs.getBoolean("featured");
            status = rs.getString("status");
            publishedAt = instant(rs, "published_at");
            version = rs.getLong("version");
            updatedAt = rs.getTimestamp("updated_at").toInstant();
        }
    }
}
