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
 * and records the details. Used by the seeder now and the admin image manager in Phase 7.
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

    public record NewImage(String imageType, String altText, boolean primary, int position,
                           String source, String licence, String credit, boolean illustrative, String createdBy) {
    }

    /** Returns the new image id. Throws {@code ImageRejectedException} if the file breaks a rule. */
    @Transactional
    public long add(long colourwayId, byte[] bytes, NewImage image) {
        // Lock the colourway row so concurrent uploads cannot pass the 12-image limit together.
        String path = jdbc.sql("""
                        SELECT p.slug || '/' || lower(c.style_code) FROM colourway c JOIN product p ON p.id = c.product_id
                        WHERE c.id = :id FOR UPDATE OF c
                        """)
                .param("id", colourwayId).query(String.class).optional()
                .orElseThrow(() -> ApiException.notFound("Colourway"));
        int count = jdbc.sql("SELECT count(*) FROM product_image WHERE colourway_id = :id AND deleted_at IS NULL")
                .param("id", colourwayId).query(Integer.class).single();
        if (count >= maxPerColourway) {
            throw new ApiException(ErrorCode.CONFLICT, "This colour already has " + maxPerColourway + " images, the maximum.");
        }

        InspectedImage inspected = inspector.inspect(bytes);
        String uploadHash = ImageInspector.sha256Hex(bytes);
        // Named by the uploaded file's hash: the same upload maps to the same key, a new upload never overwrites.
        String key = "products/" + path + "/" + uploadHash.substring(0, 20) + "." + inspected.format().extension();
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

    /** Hides the image at once and removes its file. Phase 7 replaces the file removal with a cleanup job. */
    @Transactional
    public void remove(long imageId) {
        jdbc.sql("UPDATE product_image SET deleted_at = now(), is_primary = FALSE, updated_at = now() WHERE id = :id")
                .param("id", imageId).update();
    }

    public record ExistingImage(long id, String storageKey, String uploadHash) {
    }
}
