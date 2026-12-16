package com.blockandsole.catalog;

import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.storage.ImageInspector;
import com.blockandsole.shared.storage.ImageInspector.InspectedImage;
import com.blockandsole.shared.storage.StorageProperties;
import com.blockandsole.shared.storage.StorageService;
import com.blockandsole.shared.storage.StorageService.StoredFile;
import java.util.Locale;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Adds product images: checks the file, strips metadata, stores it through {@link StorageService}
 * and records the details. Used by the seeder and the admin image manager. The server always reads the
 * real format, size and dimensions from the file; nothing the browser says about the file is trusted.
 */
@Service
public class ProductImageService {

    private final JdbcClient jdbc;
    private final ImageInspector inspector;
    private final StorageService storage;
    private final int maxPerColourway;

    public ProductImageService(JdbcClient jdbc, ImageInspector inspector, StorageService storage, StorageProperties properties) {
        this.jdbc = jdbc;
        this.inspector = inspector;
        this.storage = storage;
        this.maxPerColourway = properties.limits().maxImagesPerColourway();
    }

    public int maxPerColourway() {
        return maxPerColourway;
    }

    public record NewImage(String imageType, String altText, boolean primary, int position,
                           String source, String licence, String credit, boolean illustrative, String createdBy) {
    }

    /** Returns the new image id. Throws {@code ImageRejectedException} if the file breaks a rule. */
    @Transactional
    public long add(long colourwayId, byte[] bytes, NewImage image) {
        String path = lockColourway(colourwayId);
        checkRoom(colourwayId);
        return insert(colourwayId, path, bytes, image);
    }

    /**
     * Admin upload: adds the file at the end of the gallery. The first image of a colour becomes its
     * primary image and its main view; later ones default to gallery views.
     */
    @Transactional
    public long addToGallery(long colourwayId, byte[] bytes, String imageType, String createdBy) {
        String path = lockColourway(colourwayId);
        checkRoom(colourwayId);
        boolean hasPrimary = hasPrimary(colourwayId);
        String type = imageType != null ? imageType : (hasPrimary ? "GALLERY" : "MAIN");
        return insert(colourwayId, path, bytes,
                new NewImage(type, null, !hasPrimary, nextPosition(colourwayId), "Admin upload", null, null, false, createdBy));
    }

    /**
     * Swaps the file of an image and keeps its place: same position, type, alt text and primary flag.
     * The old image is hidden at once; the clean-up job removes its file later. Returns the new image id.
     */
    @Transactional
    public long replace(long imageId, byte[] bytes, String replacedBy) {
        long colourwayId = jdbc.sql("SELECT colourway_id FROM product_image WHERE id = :id AND deleted_at IS NULL")
                .param("id", imageId).query(Long.class).optional()
                .orElseThrow(() -> ApiException.notFound("Image"));
        String path = lockColourway(colourwayId);
        var old = jdbc.sql("""
                        SELECT image_type, alt_text, position, is_primary, storage_key FROM product_image
                        WHERE id = :id AND colourway_id = :c AND deleted_at IS NULL
                        """)
                .param("id", imageId).param("c", colourwayId)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getInt(3), rs.getBoolean(4), rs.getString(5)})
                .optional().orElseThrow(() -> ApiException.notFound("Image"));
        if (((String) old[4]).contains("/" + ImageInspector.sha256Hex(bytes).substring(0, 20) + ".")) {
            throw new ApiException(ErrorCode.CONFLICT, "That is the same file as the current image.");
        }
        jdbc.sql("""
                        UPDATE product_image SET deleted_at = now(), deleted_by = :by, is_primary = FALSE,
                               version = version + 1, updated_at = now()
                        WHERE id = :id
                        """)
                .param("by", replacedBy).param("id", imageId).update();
        return insert(colourwayId, path, bytes, new NewImage((String) old[0], (String) old[1], (Boolean) old[3],
                (Integer) old[2], "Admin upload", null, null, false, replacedBy));
    }

    /** Copies an image's stored file into another colour's gallery (as primary if that colour has none). */
    @Transactional
    public long copy(long imageId, long targetColourwayId, String createdBy) {
        var source = jdbc.sql("""
                        SELECT storage_key, image_type, alt_text, source, licence, credit, illustrative FROM product_image
                        WHERE id = :id AND deleted_at IS NULL AND status = 'READY'
                        """)
                .param("id", imageId)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getBoolean(7)})
                .optional().orElseThrow(() -> ApiException.notFound("Image"));
        String path = lockColourway(targetColourwayId);
        checkRoom(targetColourwayId);
        byte[] bytes = storage.read((String) source[0]);
        return insert(targetColourwayId, path, bytes, new NewImage((String) source[1], (String) source[2],
                !hasPrimary(targetColourwayId), nextPosition(targetColourwayId), (String) source[3], (String) source[4],
                (String) source[5], (Boolean) source[6], createdBy));
    }

    /** The live image that came from {@code source} (for example a seed file), with the hash of the file as uploaded. */
    public Optional<ExistingImage> findBySource(long colourwayId, String source) {
        return jdbc.sql("""
                        SELECT id, storage_key, upload_hash FROM product_image
                        WHERE colourway_id = :id AND source = :source AND deleted_at IS NULL
                        ORDER BY id DESC LIMIT 1
                        """)
                .param("id", colourwayId).param("source", source)
                .query((rs, n) -> new ExistingImage(rs.getLong(1), rs.getString(2), rs.getString(3)))
                .optional();
    }

    /** Hides the image at once; {@code ImageCleanupJob} removes its file later. */
    @Transactional
    public void remove(long imageId) {
        jdbc.sql("""
                        UPDATE product_image SET deleted_at = now(), deleted_by = 'system', is_primary = FALSE,
                               version = version + 1, updated_at = now()
                        WHERE id = :id AND deleted_at IS NULL
                        """)
                .param("id", imageId).update();
    }

    public record ExistingImage(long id, String storageKey, String uploadHash) {
    }

    // ---------------------------------------------------------------------------------------------

    /** Locks the colourway row so concurrent uploads cannot pass the image limit together; returns its storage path. */
    private String lockColourway(long colourwayId) {
        return jdbc.sql("""
                        SELECT p.slug || '/' || lower(c.style_code) FROM colourway c JOIN product p ON p.id = c.product_id
                        WHERE c.id = :id FOR UPDATE OF c
                        """)
                .param("id", colourwayId).query(String.class).optional()
                .orElseThrow(() -> ApiException.notFound("Colourway"));
    }

    private void checkRoom(long colourwayId) {
        int count = jdbc.sql("SELECT count(*) FROM product_image WHERE colourway_id = :id AND deleted_at IS NULL")
                .param("id", colourwayId).query(Integer.class).single();
        if (count >= maxPerColourway) {
            throw new ApiException(ErrorCode.LIMIT_REACHED, "This colour already has " + maxPerColourway + " images, the maximum.");
        }
    }

    private boolean hasPrimary(long colourwayId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM product_image WHERE colourway_id = :id AND is_primary AND deleted_at IS NULL)")
                .param("id", colourwayId).query(Boolean.class).single();
    }

    private int nextPosition(long colourwayId) {
        return jdbc.sql("SELECT COALESCE(max(position) + 1, 0) FROM product_image WHERE colourway_id = :id AND deleted_at IS NULL")
                .param("id", colourwayId).query(Integer.class).single();
    }

    /** Named by the uploaded file's hash: the same upload maps to the same key, a new upload never overwrites. */
    private static String key(String path, byte[] uploaded, InspectedImage inspected) {
        return "products/" + path + "/" + ImageInspector.sha256Hex(uploaded).substring(0, 20) + "." + inspected.format().extension();
    }

    private long insert(long colourwayId, String path, byte[] bytes, NewImage image) {
        InspectedImage inspected = inspector.inspect(bytes);
        String uploadHash = ImageInspector.sha256Hex(bytes);
        String key = key(path, bytes, inspected);

        // The same file again: refuse it if it is already in the gallery; reuse the key if it was deleted.
        var existing = jdbc.sql("""
                        SELECT id, deleted_at IS NOT NULL FROM product_image
                        WHERE storage_provider = :provider AND storage_key = :key FOR UPDATE
                        """)
                .param("provider", storage.provider().name()).param("key", key)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getBoolean(2)})
                .optional();
        if (existing.isPresent()) {
            if (!(Boolean) existing.get()[1]) {
                throw new ApiException(ErrorCode.CONFLICT, "This image is already in this colour's gallery.");
            }
            jdbc.sql("DELETE FROM product_image WHERE id = :id").param("id", existing.get()[0]).update();
        }
        StoredFile stored = storage.store(key, inspected.bytes(), inspected.format());

        if (image.primary()) {
            jdbc.sql("UPDATE product_image SET is_primary = FALSE, updated_at = now() WHERE colourway_id = :id AND is_primary")
                    .param("id", colourwayId).update();
        }
        return jdbc.sql("""
                        INSERT INTO product_image (colourway_id, storage_provider, storage_key, url, image_type, alt_text,
                            position, is_primary, width, height, file_size, format, content_hash, source, licence, credit,
                            illustrative, status, created_by, upload_hash)
                        VALUES (:colourway, :provider, :key, :url, :type, :alt, :position, :primary, :width, :height, :size,
                            :format, :hash, :source, :licence, :credit, :illustrative, 'READY', :createdBy, :uploadHash)
                        RETURNING id
                        """)
                .param("colourway", colourwayId)
                .param("provider", stored.provider().name())
                .param("key", stored.key())
                .param("url", stored.url())
                .param("type", image.imageType().toUpperCase(Locale.ROOT))
                .param("alt", image.altText())
                .param("position", image.position())
                .param("primary", image.primary())
                .param("width", inspected.width())
                .param("height", inspected.height())
                .param("size", (long) inspected.bytes().length)
                .param("format", inspected.format().id())
                .param("hash", inspected.sha256())
                .param("source", image.source())
                .param("licence", image.licence())
                .param("credit", image.credit())
                .param("illustrative", image.illustrative())
                .param("createdBy", image.createdBy())
                .param("uploadHash", uploadHash)
                .query(Long.class).single();
    }
}
