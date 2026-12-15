package com.blockandsole.content;

import com.blockandsole.shared.storage.ImageInspector;
import com.blockandsole.shared.storage.ImageInspector.InspectedImage;
import com.blockandsole.shared.storage.StorageService;
import com.blockandsole.shared.storage.StorageService.StoredFile;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Campaign and editorial photos. Same checks as product images; licence and credit are required. */
@Service
public class MediaAssetService {

    private final JdbcClient jdbc;
    private final ImageInspector inspector;
    private final StorageService storage;

    public MediaAssetService(JdbcClient jdbc, ImageInspector inspector, StorageService storage) {
        this.jdbc = jdbc;
        this.inspector = inspector;
        this.storage = storage;
    }

    public record NewAsset(String alt, String source, String licence, String credit, String creditUrl) {
    }

    /** Stores the photo, or returns the existing asset when the same file was stored before. */
    @Transactional
    public long addOrFind(byte[] bytes, NewAsset asset) {
        InspectedImage image = inspector.inspect(bytes);
        String key = "content/" + image.sha256().substring(0, 24) + "." + image.format().extension();
        Optional<Long> existing = jdbc.sql("SELECT id FROM media_asset WHERE storage_provider = :p AND storage_key = :k")
                .param("p", storage.provider().name()).param("k", key).query(Long.class).optional();
        if (existing.isPresent()) {
            jdbc.sql("""
                    UPDATE media_asset SET alt_text = :alt, source = :source, licence = :licence, credit = :credit,
                        credit_url = :creditUrl, updated_at = now() WHERE id = :id
                    """).param("alt", asset.alt()).param("source", asset.source()).param("licence", asset.licence())
                    .param("credit", asset.credit()).param("creditUrl", asset.creditUrl()).param("id", existing.get())
                    .update();
            return existing.get();
        }
        StoredFile stored = storage.store(key, image.bytes(), image.format());
        return jdbc.sql("""
                        INSERT INTO media_asset (storage_provider, storage_key, url, alt_text, width, height, file_size,
                            format, content_hash, source, licence, credit, credit_url)
                        VALUES (:provider, :key, :url, :alt, :width, :height, :size, :format, :hash, :source, :licence,
                            :credit, :creditUrl)
                        RETURNING id
                        """)
                .param("provider", stored.provider().name()).param("key", stored.key()).param("url", stored.url())
                .param("alt", asset.alt()).param("width", image.width()).param("height", image.height())
                .param("size", (long) image.bytes().length).param("format", image.format().id())
                .param("hash", image.sha256()).param("source", asset.source()).param("licence", asset.licence())
                .param("credit", asset.credit()).param("creditUrl", asset.creditUrl())
                .query(Long.class).single();
    }
}
