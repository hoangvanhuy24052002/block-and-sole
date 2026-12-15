package com.blockandsole.catalog;

import com.blockandsole.shared.storage.StorageService;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * {@code verify-images} (spec section 7): every colourway of every published product must have a
 * ready primary image whose file loads from storage and decodes. Returns one line per problem.
 */
@Component
public class ImageVerifier {

    private final JdbcClient jdbc;
    private final StorageService storage;

    public ImageVerifier(JdbcClient jdbc, StorageService storage) {
        this.jdbc = jdbc;
        this.storage = storage;
    }

    public record Problem(String product, String styleCode, String reason) {
        @Override
        public String toString() {
            return product + " / " + styleCode + ": " + reason;
        }
    }

    public List<Problem> verify() {
        List<Problem> problems = new ArrayList<>();
        jdbc.sql("""
                        SELECT p.slug, c.style_code, i.storage_provider, i.storage_key
                        FROM product p
                        JOIN colourway c ON c.product_id = p.id AND c.active
                        LEFT JOIN product_image i ON i.colourway_id = c.id AND i.is_primary AND i.deleted_at IS NULL
                             AND i.status = 'READY'
                        WHERE p.status IN ('ACTIVE', 'COMING_SOON')
                        ORDER BY p.slug, c.position
                        """)
                .query((rs, n) -> {
                    String product = rs.getString("slug");
                    String code = rs.getString("style_code");
                    String key = rs.getString("storage_key");
                    if (key == null) {
                        problems.add(new Problem(product, code, "no ready primary image"));
                    } else if (!storage.provider().name().equals(rs.getString("storage_provider"))) {
                        problems.add(new Problem(product, code, "image is in " + rs.getString("storage_provider")
                                + " storage, but the app uses " + storage.provider()));
                    } else {
                        try {
                            if (ImageIO.read(new ByteArrayInputStream(storage.read(key))) == null) {
                                problems.add(new Problem(product, code, "primary image does not decode"));
                            }
                        } catch (Exception e) {
                            problems.add(new Problem(product, code, "primary image could not be loaded"));
                        }
                    }
                    return null;
                })
                .list();
        return problems;
    }
}
