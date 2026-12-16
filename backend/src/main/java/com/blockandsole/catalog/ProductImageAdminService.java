package com.blockandsole.catalog;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.catalog.ProductAdminApi.ImageInput;
import com.blockandsole.catalog.ProductAdminApi.ImageIssue;
import com.blockandsole.catalog.ProductAdminApi.ImageIssuePage;
import com.blockandsole.catalog.ProductAdminSupport.ProductRef;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The admin image manager (spec section 7): upload, edit details, choose the primary image, reorder,
 * replace, delete, copy or move to another colour, and the list of colours with image problems.
 * Every change is audited. Deleting hides an image at once; {@code ImageCleanupJob} removes the file later.
 * The primary image of a live colour cannot be deleted or moved until another is chosen.
 */
@Service
public class ProductImageAdminService {

    record ImageSnapshot(long colourwayId, String type, String altText, int position, boolean primary, String source,
                         String licence, String credit, boolean illustrative) {
    }

    private final JdbcClient jdbc;
    private final ProductImageService images;
    private final AuditService audit;
    private final CatalogueCache cache;
    private final ProductAdminSupport support;
    private final Clock clock;

    public ProductImageAdminService(JdbcClient jdbc, ProductImageService images, AuditService audit, CatalogueCache cache,
                                    ProductAdminSupport support, Clock clock) {
        this.jdbc = jdbc;
        this.images = images;
        this.audit = audit;
        this.cache = cache;
        this.support = support;
        this.clock = clock;
    }

    @Transactional
    public long upload(long colourwayId, byte[] bytes, String imageType, long actorId) {
        ProductRef product = support.lockProductOfColourway(colourwayId);
        long id = images.addToGallery(colourwayId, bytes, imageType, actorName(actorId));
        audit.record(actorId, new Change("image.upload", "image", id, "Uploaded an image for " + product.name(), null,
                snapshot(id)));
        cache.evictAll();
        return product.id();
    }

    @Transactional
    public long update(long imageId, ImageInput in, long actorId) {
        ImageRow row = lockImage(imageId);
        ProductRef product = support.lockProductOfColourway(row.snapshot().colourwayId());
        if (row.version() != in.version()) {
            throw BrandAdminService.stale();
        }
        jdbc.sql("""
                        UPDATE product_image SET image_type = :type, alt_text = :alt, source = :source, licence = :licence,
                            credit = :credit, illustrative = :illustrative, version = version + 1, updated_at = :now
                        WHERE id = :id
                        """)
                .param("type", in.imageType()).param("alt", ProductAdminService.clean(in.altText()))
                .param("source", ProductAdminService.clean(in.source())).param("licence", ProductAdminService.clean(in.licence()))
                .param("credit", ProductAdminService.clean(in.credit())).param("illustrative", in.illustrative())
                .param("now", Timestamp.from(clock.instant())).param("id", imageId).update();
        support.guardLive(product.id(), product.status());
        ImageSnapshot after = snapshot(imageId);
        if (!row.snapshot().equals(after)) {
            audit.record(actorId, new Change("image.update", "image", imageId, "Edited image details for " + product.name(),
                    row.snapshot(), after));
        }
        cache.evictAll();
        return product.id();
    }

    /** Makes this image the colour's primary image. The colour row lock makes concurrent requests leave one primary. */
    @Transactional
    public long makePrimary(long imageId, long actorId) {
        long colourwayId = colourOf(imageId);
        ProductRef product = support.lockProductOfColourway(colourwayId);
        lockColour(colourwayId);
        ImageRow row = lockImage(imageId);
        if (!"READY".equals(row.status())) {
            throw new ApiException(ErrorCode.CONFLICT, "Only a ready image can be the primary image.");
        }
        if (row.snapshot().primary()) {
            return product.id();
        }
        Long previous = jdbc.sql("SELECT id FROM product_image WHERE colourway_id = :c AND is_primary AND deleted_at IS NULL")
                .param("c", colourwayId).query(Long.class).optional().orElse(null);
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.sql("UPDATE product_image SET is_primary = FALSE, version = version + 1, updated_at = :now WHERE colourway_id = :c AND is_primary")
                .param("c", colourwayId).param("now", now).update();
        jdbc.sql("UPDATE product_image SET is_primary = TRUE, version = version + 1, updated_at = :now WHERE id = :id")
                .param("id", imageId).param("now", now).update();
        support.guardLive(product.id(), product.status());
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("primaryImageId", previous);
        audit.record(actorId, new Change("image.primary", "image", imageId, "Chose a new primary image for " + product.name(),
                before, Map.of("primaryImageId", imageId)));
        cache.evictAll();
        return product.id();
    }

    /** Puts the colour's images in the given order. The list must name every live image of the colour once. */
    @Transactional
    public long reorder(long colourwayId, List<Long> imageIds, long actorId) {
        ProductRef product = support.lockProductOfColourway(colourwayId);
        lockColour(colourwayId);
        List<Long> current = jdbc.sql("SELECT id FROM product_image WHERE colourway_id = :c AND deleted_at IS NULL ORDER BY position, id")
                .param("c", colourwayId).query(Long.class).list();
        if (imageIds.size() != current.size() || !new HashSet<>(imageIds).equals(new HashSet<>(current))) {
            throw new ApiException(ErrorCode.STALE_VERSION, "The gallery changed since you opened it. Reload and try again.");
        }
        if (current.equals(imageIds)) {
            return product.id();
        }
        Timestamp now = Timestamp.from(clock.instant());
        for (int i = 0; i < imageIds.size(); i++) {
            jdbc.sql("UPDATE product_image SET position = :p, version = version + 1, updated_at = :now WHERE id = :id")
                    .param("p", i).param("now", now).param("id", imageIds.get(i)).update();
        }
        audit.record(actorId, new Change("image.reorder", "colourway", colourwayId, "Reordered images of " + product.name(),
                Map.of("order", current), Map.of("order", imageIds)));
        cache.evictAll();
        return product.id();
    }

    /** New file, same place: position, type, alt text and primary flag are kept. */
    @Transactional
    public long replace(long imageId, byte[] bytes, long actorId) {
        long colourwayId = colourOf(imageId);
        ProductRef product = support.lockProductOfColourway(colourwayId);
        ImageSnapshot before = snapshot(imageId);
        long newId = images.replace(imageId, bytes, actorName(actorId));
        support.guardLive(product.id(), product.status());
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("replacedImageId", imageId);
        after.put("image", snapshot(newId));
        audit.record(actorId, new Change("image.replace", "image", newId, "Replaced an image of " + product.name(), before, after));
        cache.evictAll();
        return product.id();
    }

    @Transactional
    public long delete(long imageId, long version, long actorId) {
        long colourwayId = colourOf(imageId);
        ProductRef product = support.lockProductOfColourway(colourwayId);
        lockColour(colourwayId);
        ImageRow row = lockImage(imageId);
        if (row.version() != version) {
            throw BrandAdminService.stale();
        }
        if (row.snapshot().primary() && product.live() && colourActive(colourwayId)) {
            throw new ApiException(ErrorCode.CONFLICT, "This is the primary image of a live product. Choose another primary image first.");
        }
        jdbc.sql("""
                        UPDATE product_image SET deleted_at = :now, deleted_by = :by, is_primary = FALSE, version = version + 1,
                            updated_at = :now
                        WHERE id = :id
                        """)
                .param("now", Timestamp.from(clock.instant())).param("by", actorName(actorId)).param("id", imageId).update();
        support.guardLive(product.id(), product.status());
        audit.record(actorId, new Change("image.delete", "image", imageId, "Deleted an image of " + product.name(),
                row.snapshot(), null));
        cache.evictAll();
        return product.id();
    }

    /** Copies or moves an image to another colour of the same product. */
    @Transactional
    public long transfer(long imageId, long targetColourwayId, String mode, long actorId) {
        long sourceColourwayId = colourOf(imageId);
        if (sourceColourwayId == targetColourwayId) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choose a different colour.");
        }
        ProductRef product = support.lockProductOfColourway(sourceColourwayId);
        Long targetProduct = jdbc.sql("SELECT product_id FROM colourway WHERE id = :id").param("id", targetColourwayId)
                .query(Long.class).optional().orElse(null);
        if (!Objects.equals(targetProduct, product.id())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Images can only go to another colour of the same product.");
        }
        // Lock both colours in id order so two transfers in opposite directions cannot deadlock.
        lockColour(Math.min(sourceColourwayId, targetColourwayId));
        lockColour(Math.max(sourceColourwayId, targetColourwayId));
        String targetName = jdbc.sql("SELECT name FROM colourway WHERE id = :id").param("id", targetColourwayId)
                .query(String.class).single();
        if ("COPY".equals(mode)) {
            long copyId = images.copy(imageId, targetColourwayId, actorName(actorId));
            support.guardLive(product.id(), product.status());
            audit.record(actorId, new Change("image.copy", "image", copyId,
                    "Copied an image of " + product.name() + " to " + targetName, Map.of("sourceImageId", imageId), snapshot(copyId)));
            cache.evictAll();
            return product.id();
        }
        ImageRow row = lockImage(imageId);
        if (row.snapshot().primary() && product.live() && colourActive(sourceColourwayId)) {
            throw new ApiException(ErrorCode.CONFLICT, "This is the primary image of a live colour. Choose another primary image first.");
        }
        int count = jdbc.sql("SELECT count(*) FROM product_image WHERE colourway_id = :c AND deleted_at IS NULL")
                .param("c", targetColourwayId).query(Integer.class).single();
        int max = images.maxPerColourway();
        if (count >= max) {
            throw new ApiException(ErrorCode.LIMIT_REACHED, "That colour already has " + max + " images, the maximum.");
        }
        boolean targetHasPrimary = jdbc.sql("SELECT EXISTS (SELECT 1 FROM product_image WHERE colourway_id = :c AND is_primary AND deleted_at IS NULL)")
                .param("c", targetColourwayId).query(Boolean.class).single();
        int position = jdbc.sql("SELECT COALESCE(max(position) + 1, 0) FROM product_image WHERE colourway_id = :c AND deleted_at IS NULL")
                .param("c", targetColourwayId).query(Integer.class).single();
        jdbc.sql("""
                        UPDATE product_image SET colourway_id = :target, is_primary = :primary, position = :position,
                            version = version + 1, updated_at = :now
                        WHERE id = :id
                        """)
                .param("target", targetColourwayId)
                .param("primary", !targetHasPrimary && "READY".equals(row.status()))
                .param("position", position).param("now", Timestamp.from(clock.instant())).param("id", imageId).update();
        support.guardLive(product.id(), product.status());
        audit.record(actorId, new Change("image.move", "image", imageId,
                "Moved an image of " + product.name() + " to " + targetName, row.snapshot(), snapshot(imageId)));
        cache.evictAll();
        return product.id();
    }

    /**
     * Colours of products that are not archived with an image problem: no ready primary image, a primary
     * image without alt text, images without alt text, or images that failed. Live products first.
     */
    @Transactional(readOnly = true)
    public ImageIssuePage issues(int page, int pageSize) {
        int p = Math.max(1, page);
        int size = Math.min(100, Math.max(1, pageSize));
        String base = """
                FROM (
                    SELECT p.id AS product_id, p.name AS product_name, p.status, p.updated_at, c.id AS colourway_id,
                           c.name AS colour_name, c.style_code, c.position,
                           NOT EXISTS (SELECT 1 FROM product_image i WHERE i.colourway_id = c.id AND i.is_primary
                                       AND i.deleted_at IS NULL AND i.status = 'READY') AS no_primary,
                           EXISTS (SELECT 1 FROM product_image i WHERE i.colourway_id = c.id AND i.is_primary
                                   AND i.deleted_at IS NULL AND COALESCE(TRIM(i.alt_text), '') = '') AS primary_no_alt,
                           (SELECT count(*) FROM product_image i WHERE i.colourway_id = c.id AND i.deleted_at IS NULL
                              AND COALESCE(TRIM(i.alt_text), '') = '') AS missing_alt,
                           (SELECT count(*) FROM product_image i WHERE i.colourway_id = c.id AND i.deleted_at IS NULL
                              AND i.status = 'FAILED') AS failed
                    FROM colourway c JOIN product p ON p.id = c.product_id
                    WHERE p.status <> 'ARCHIVED' AND c.active
                ) x
                WHERE no_primary OR primary_no_alt OR missing_alt > 0 OR failed > 0
                """;
        List<ImageIssue> items = jdbc.sql("SELECT * " + base + """
                        ORDER BY CASE WHEN status IN ('ACTIVE', 'COMING_SOON') THEN 0 ELSE 1 END, updated_at DESC,
                                 product_id, position, colourway_id
                        LIMIT :limit OFFSET :offset
                        """)
                .param("limit", size).param("offset", (long) (p - 1) * size)
                .query((rs, n) -> new ImageIssue(rs.getLong("product_id"), rs.getString("product_name"), rs.getString("status"),
                        rs.getLong("colourway_id"), rs.getString("colour_name"), rs.getString("style_code"),
                        rs.getBoolean("no_primary"), rs.getBoolean("primary_no_alt"), rs.getInt("missing_alt"),
                        rs.getInt("failed")))
                .list();
        long total = jdbc.sql("SELECT count(*) " + base).query(Long.class).single();
        return new ImageIssuePage(items, p, size, total);
    }

    // ---------------------------------------------------------------------------------------------

    private record ImageRow(ImageSnapshot snapshot, String status, long version) {
    }

    private ImageRow lockImage(long imageId) {
        return jdbc.sql("SELECT * FROM product_image WHERE id = :id AND deleted_at IS NULL FOR UPDATE")
                .param("id", imageId)
                .query((rs, n) -> new ImageRow(new ImageSnapshot(rs.getLong("colourway_id"), rs.getString("image_type"),
                        rs.getString("alt_text"), rs.getInt("position"), rs.getBoolean("is_primary"), rs.getString("source"),
                        rs.getString("licence"), rs.getString("credit"), rs.getBoolean("illustrative")),
                        rs.getString("status"), rs.getLong("version")))
                .optional().orElseThrow(() -> ApiException.notFound("Image"));
    }

    private ImageSnapshot snapshot(long imageId) {
        return jdbc.sql("SELECT * FROM product_image WHERE id = :id").param("id", imageId)
                .query((rs, n) -> new ImageSnapshot(rs.getLong("colourway_id"), rs.getString("image_type"),
                        rs.getString("alt_text"), rs.getInt("position"), rs.getBoolean("is_primary"), rs.getString("source"),
                        rs.getString("licence"), rs.getString("credit"), rs.getBoolean("illustrative")))
                .single();
    }

    private long colourOf(long imageId) {
        return jdbc.sql("SELECT colourway_id FROM product_image WHERE id = :id AND deleted_at IS NULL").param("id", imageId)
                .query(Long.class).optional().orElseThrow(() -> ApiException.notFound("Image"));
    }

    private void lockColour(long colourwayId) {
        jdbc.sql("SELECT id FROM colourway WHERE id = :id FOR UPDATE").param("id", colourwayId).query(Long.class).single();
    }

    private boolean colourActive(long colourwayId) {
        return jdbc.sql("SELECT active FROM colourway WHERE id = :id").param("id", colourwayId).query(Boolean.class).single();
    }

    private String actorName(long actorId) {
        String name = jdbc.sql("SELECT first_name || ' ' || last_name FROM app_user WHERE id = :id").param("id", actorId)
                .query(String.class).single();
        return ProductAdminService.truncate(name, 120);
    }
}
