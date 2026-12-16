package com.blockandsole.catalog;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.catalog.CatalogueAdminApi.AdminBrand;
import com.blockandsole.catalog.CatalogueAdminApi.BrandInput;
import com.blockandsole.catalog.CatalogueAdminApi.BrandLogo;
import com.blockandsole.catalog.CatalogueAdminApi.BrandPage;
import com.blockandsole.catalog.CatalogueAdminApi.BrandSnapshot;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import com.blockandsole.shared.storage.ImageInspector;
import com.blockandsole.shared.storage.ImageInspector.InspectedImage;
import com.blockandsole.shared.storage.StorageService;
import com.blockandsole.shared.storage.StorageService.StoredFile;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin brand management (spec section 14). Every change is checked against the version the admin loaded
 * (optimistic locking), written to the audit log, and clears the catalogue caches after commit.
 * Deactivating a brand hides its products from the shop; a brand with products cannot be deleted.
 */
@Service
public class BrandAdminService {

    private static final String SELECT = """
            SELECT b.*,
                   (SELECT count(*) FROM product p WHERE p.brand_id = b.id) AS product_count,
                   (SELECT count(*) FROM product p WHERE p.brand_id = b.id AND p.status IN ('ACTIVE', 'COMING_SOON')
                      AND EXISTS (SELECT 1 FROM colourway_listing cw WHERE cw.product_id = p.id)) AS live_count
            FROM brand b
            """;

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final CatalogueCache cache;
    private final SearchTextIndexer indexer;
    private final Clock clock;
    private final ImageInspector inspector;
    private final StorageService storage;
    private final ImageUrls imageUrls;
    private final ProductAdminSupport support;
    private final int logoMinShortSide;

    public BrandAdminService(JdbcClient jdbc, AuditService audit, CatalogueCache cache, SearchTextIndexer indexer,
                             Clock clock, ImageInspector inspector, StorageService storage, ImageUrls imageUrls,
                             ProductAdminSupport support,
                             @Value("${app.storage.logo-min-short-side:200}") int logoMinShortSide) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.cache = cache;
        this.indexer = indexer;
        this.clock = clock;
        this.inspector = inspector;
        this.storage = storage;
        this.imageUrls = imageUrls;
        this.support = support;
        this.logoMinShortSide = logoMinShortSide;
    }

    /** Brands by name; {@code q} matches name or slug. */
    @Transactional(readOnly = true)
    public BrandPage list(String q, int page, int pageSize) {
        int p = Math.max(1, page);
        int size = Math.min(100, Math.max(1, pageSize));
        String filter = (q == null || q.isBlank()) ? "" : "%" + escapeLike(q.trim().toLowerCase(Locale.ROOT)) + "%";
        String where = filter.isEmpty() ? "TRUE" : "(lower(b.name) LIKE :q OR b.slug LIKE :q)";
        var listQuery = jdbc.sql(SELECT + " WHERE " + where + " ORDER BY lower(b.name), b.id LIMIT :limit OFFSET :offset")
                .param("limit", size).param("offset", (long) (p - 1) * size);
        var countQuery = jdbc.sql("SELECT count(*) FROM brand b WHERE " + where);
        if (!filter.isEmpty()) {
            listQuery = listQuery.param("q", filter);
            countQuery = countQuery.param("q", filter);
        }
        return new BrandPage(listQuery.query(this::view).list(), p, size, countQuery.query(Long.class).single());
    }

    @Transactional(readOnly = true)
    public AdminBrand get(long id) {
        return jdbc.sql(SELECT + " WHERE b.id = :id").param("id", id).query(this::view).optional()
                .orElseThrow(() -> ApiException.notFound("Brand"));
    }

    @Transactional
    public AdminBrand create(BrandInput in, long actorId) {
        BrandSnapshot after = snapshot(in);
        checkUnique(after, null);
        long id;
        try {
            id = jdbc.sql("""
                            INSERT INTO brand (slug, name, description, featured, active, created_at, updated_at)
                            VALUES (:slug, :name, :description, :featured, :active, :now, :now) RETURNING id
                            """)
                    .param("slug", after.slug()).param("name", after.name()).param("description", after.description())
                    .param("featured", after.featured()).param("active", after.active())
                    .param("now", Timestamp.from(clock.instant()))
                    .query(Long.class).single();
        } catch (DuplicateKeyException e) {
            throw duplicate();
        }
        audit.record(actorId, new Change("brand.create", "brand", id, "Created brand " + after.name(), null, after));
        cache.evictAll();
        return get(id);
    }

    @Transactional
    public AdminBrand update(long id, BrandInput in, long actorId) {
        if (in.version() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.",
                    List.of(new FieldErrorDto("version", "NotNull", "The version you loaded is required.")));
        }
        BrandSnapshot before = lockSnapshot(id, in.version());
        BrandSnapshot after = snapshot(in);
        checkUnique(after, id);
        try {
            jdbc.sql("""
                            UPDATE brand SET slug = :slug, name = :name, description = :description, featured = :featured,
                                   active = :active, version = version + 1, updated_at = :now
                            WHERE id = :id
                            """)
                    .param("slug", after.slug()).param("name", after.name()).param("description", after.description())
                    .param("featured", after.featured()).param("active", after.active())
                    .param("now", Timestamp.from(clock.instant())).param("id", id)
                    .update();
        } catch (DuplicateKeyException e) {
            throw duplicate();
        }
        if (!before.equals(after)) {
            audit.record(actorId, new Change("brand.update", "brand", id, "Edited brand " + after.name(), before, after));
        }
        if (!before.name().equals(after.name())) {
            indexer.refreshBrand(id);
        }
        cache.evictAll();
        return get(id);
    }

    /** Only a brand without products (and not named by a coupon) can be deleted; otherwise deactivate it. */
    @Transactional
    public void delete(long id, long version, long actorId) {
        BrandSnapshot before = lockSnapshot(id, version);
        long products = jdbc.sql("SELECT count(*) FROM product WHERE brand_id = :id").param("id", id)
                .query(Long.class).single();
        if (products > 0) {
            throw new ApiException(ErrorCode.IN_USE,
                    "This brand has " + products + " product(s). Move or archive them, or deactivate the brand instead.");
        }
        boolean inCoupon = jdbc.sql("SELECT EXISTS (SELECT 1 FROM coupon_target WHERE target_type = 'BRAND' AND target_id = :id)")
                .param("id", id).query(Boolean.class).single();
        if (inCoupon) {
            throw new ApiException(ErrorCode.IN_USE, "A coupon names this brand. Deactivate the brand instead.");
        }
        String logoKey = jdbc.sql("SELECT logo_storage_key FROM brand WHERE id = :id").param("id", id)
                .query((rs, n) -> java.util.Optional.ofNullable(rs.getString(1))).single().orElse(null);
        jdbc.sql("DELETE FROM brand WHERE id = :id").param("id", id).update();
        if (logoKey != null) {
            support.deleteFilesAfterCommit(List.of(logoKey));
        }
        audit.record(actorId, new Change("brand.delete", "brand", id, "Deleted brand " + before.name(), before, null));
        cache.evictAll();
    }

    /**
     * Adds or replaces the brand's logo. Same checks as product images (type read from the bytes, size, full decode,
     * metadata removed) but a smaller minimum size, since logos are shown small. The permission note is required:
     * logos are only shown with the brand's permission (spec section 6). The old file is removed after commit.
     */
    @Transactional
    public AdminBrand uploadLogo(long id, byte[] bytes, String permission, long actorId) {
        if (permission == null || permission.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.",
                    List.of(new FieldErrorDto("permission", "NotBlank", "Say who gave permission to show this logo.")));
        }
        if (permission.length() > 300) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.",
                    List.of(new FieldErrorDto("permission", "Size", "Use at most 300 characters.")));
        }
        String[] old = lockLogo(id);
        InspectedImage image = inspector.inspect(bytes, logoMinShortSide);
        String key = "brands/" + id + "/" + ImageInspector.sha256Hex(bytes).substring(0, 20) + "." + image.format().extension();
        StoredFile stored = storage.store(key, image.bytes(), image.format());
        jdbc.sql("""
                        UPDATE brand SET logo_storage_provider = :provider, logo_storage_key = :key, logo_url = :url,
                            logo_width = :width, logo_height = :height, logo_format = :format, logo_permission = :permission,
                            version = version + 1, updated_at = :now
                        WHERE id = :id
                        """)
                .param("provider", stored.provider().name()).param("key", stored.key()).param("url", stored.url())
                .param("width", image.width()).param("height", image.height()).param("format", image.format().id())
                .param("permission", permission.trim()).param("now", Timestamp.from(clock.instant())).param("id", id)
                .update();
        if (old[1] != null && !old[1].equals(key)) {
            support.deleteFilesAfterCommit(List.of(old[1]));
        }
        java.util.Map<String, Object> after = new java.util.LinkedHashMap<>();
        after.put("width", image.width());
        after.put("height", image.height());
        after.put("permission", permission.trim());
        audit.record(actorId, new Change("brand.logo", "brand", id, (old[1] == null ? "Added" : "Replaced") + " the logo of " + old[0],
                old[1] == null ? null : java.util.Map.of("permission", String.valueOf(old[2])), after));
        cache.evictAll();
        return get(id);
    }

    @Transactional
    public AdminBrand removeLogo(long id, long actorId) {
        String[] old = lockLogo(id);
        if (old[1] == null) {
            return get(id);
        }
        jdbc.sql("""
                        UPDATE brand SET logo_storage_provider = NULL, logo_storage_key = NULL, logo_url = NULL, logo_width = NULL,
                            logo_height = NULL, logo_format = NULL, logo_permission = NULL, version = version + 1, updated_at = :now
                        WHERE id = :id
                        """)
                .param("now", Timestamp.from(clock.instant())).param("id", id).update();
        support.deleteFilesAfterCommit(List.of(old[1]));
        audit.record(actorId, new Change("brand.logo-remove", "brand", id, "Removed the logo of " + old[0],
                java.util.Map.of("permission", String.valueOf(old[2])), null));
        cache.evictAll();
        return get(id);
    }

    /** Name, logo key and permission note of the brand, with the row locked. */
    private String[] lockLogo(long id) {
        return jdbc.sql("SELECT name, logo_storage_key, logo_permission FROM brand WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3)})
                .optional().orElseThrow(() -> ApiException.notFound("Brand"));
    }

    /** Locks the row and checks the version the admin loaded. */
    private BrandSnapshot lockSnapshot(long id, long version) {
        var row = jdbc.sql("SELECT slug, name, description, featured, active, version FROM brand WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query((rs, n) -> new Object[] {
                        new BrandSnapshot(rs.getString("name"), rs.getString("slug"), rs.getString("description"),
                                rs.getBoolean("featured"), rs.getBoolean("active")),
                        rs.getLong("version")})
                .optional().orElseThrow(() -> ApiException.notFound("Brand"));
        if ((long) row[1] != version) {
            throw stale();
        }
        return (BrandSnapshot) row[0];
    }

    private void checkUnique(BrandSnapshot s, Long exceptId) {
        boolean nameTaken = jdbc.sql("SELECT EXISTS (SELECT 1 FROM brand WHERE lower(name) = lower(:n) AND id IS DISTINCT FROM CAST(:id AS BIGINT))")
                .param("n", s.name()).param("id", exceptId).query(Boolean.class).single();
        boolean slugTaken = jdbc.sql("SELECT EXISTS (SELECT 1 FROM brand WHERE slug = :s AND id IS DISTINCT FROM CAST(:id AS BIGINT))")
                .param("s", s.slug()).param("id", exceptId).query(Boolean.class).single();
        List<FieldErrorDto> errors = new java.util.ArrayList<>();
        if (nameTaken) {
            errors.add(new FieldErrorDto("name", "Taken", "Another brand already has this name."));
        }
        if (slugTaken) {
            errors.add(new FieldErrorDto("slug", "Taken", "Another brand already uses this web address."));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.", errors);
        }
    }

    private static BrandSnapshot snapshot(BrandInput in) {
        String description = in.description() == null || in.description().isBlank() ? null : in.description().trim();
        return new BrandSnapshot(in.name().trim(), in.slug(), description, in.featured(), in.active());
    }

    private AdminBrand view(ResultSet rs, int n) throws SQLException {
        return new AdminBrand(rs.getLong("id"), rs.getString("slug"), rs.getString("name"), rs.getString("description"),
                rs.getBoolean("featured"), rs.getBoolean("active"), rs.getLong("product_count"), rs.getLong("live_count"),
                rs.getString("logo_storage_key") == null ? null : new BrandLogo(
                        imageUrls.original(rs.getString("logo_storage_provider"), rs.getString("logo_storage_key"), rs.getString("logo_url")),
                        rs.getInt("logo_width"), rs.getInt("logo_height"), rs.getString("logo_permission")),
                rs.getLong("version"), rs.getTimestamp("updated_at").toInstant());
    }

    static ApiException stale() {
        return new ApiException(ErrorCode.STALE_VERSION, "Someone else changed this since you opened it. Reload and try again.");
    }

    private static ApiException duplicate() {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.",
                List.of(new FieldErrorDto("slug", "Taken", "Another brand already uses this name or web address.")));
    }

    static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
