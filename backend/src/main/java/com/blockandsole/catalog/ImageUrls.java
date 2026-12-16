package com.blockandsole.catalog;

import com.blockandsole.shared.storage.StorageProperties;
import com.blockandsole.shared.storage.StorageService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import org.springframework.stereotype.Component;

/** Builds {@link ImageView}s from {@code product_image} rows using the storage that holds each file. */
@Component
public class ImageUrls {

    private final StorageService storage;
    private final List<Integer> widths;

    public ImageUrls(StorageService storage, StorageProperties properties) {
        this.storage = storage;
        this.widths = properties.limits().responsiveWidths();
    }

    /** Select list for an image joined as {@code alias}, with column names starting {@code prefix_}. */
    public static String columns(String alias, String prefix) {
        return String.join(", ",
                alias + ".id AS " + prefix + "_id", alias + ".image_type AS " + prefix + "_type",
                alias + ".storage_provider AS " + prefix + "_provider", alias + ".storage_key AS " + prefix + "_key",
                alias + ".url AS " + prefix + "_url", alias + ".width AS " + prefix + "_width",
                alias + ".height AS " + prefix + "_height", alias + ".alt_text AS " + prefix + "_alt",
                alias + ".illustrative AS " + prefix + "_illustrative", alias + ".credit AS " + prefix + "_credit");
    }

    /** Null when the joined image is absent (left join). */
    public ImageView read(ResultSet rs, String prefix) throws SQLException {
        long id = rs.getLong(prefix + "_id");
        if (rs.wasNull()) {
            return null;
        }
        return view(id, rs.getString(prefix + "_type"), rs.getString(prefix + "_provider"), rs.getString(prefix + "_key"),
                rs.getString(prefix + "_url"), rs.getInt(prefix + "_width"), rs.getInt(prefix + "_height"),
                rs.getString(prefix + "_alt"), rs.getBoolean(prefix + "_illustrative"), rs.getString(prefix + "_credit"));
    }

    /** A small copy (about 320 px wide) for admin lists, or the original when it is not wider. */
    public String thumbnail(String provider, String key, String savedUrl, Integer width) {
        if (!storage.provider().name().equals(provider)) {
            return savedUrl;
        }
        int small = widths.isEmpty() ? Integer.MAX_VALUE : widths.get(0);
        return width != null && width > small ? storage.url(key, small) : storage.url(key);
    }

    /** The original's URL from the storage that holds it now, or the saved URL after a provider switch. */
    public String original(String provider, String key, String savedUrl) {
        return storage.provider().name().equals(provider) ? storage.url(key) : savedUrl;
    }

    public ImageView view(long id, String type, String provider, String key, String savedUrl, int width, int height,
                          String alt, boolean illustrative, String credit) {
        boolean sameProvider = storage.provider().name().equals(provider);
        // Files from another provider (after a switch) keep their saved URL and lose responsive copies.
        String url = sameProvider ? storage.url(key) : savedUrl;
        String srcSet = sameProvider ? storage.srcSet(key, width, widths) : savedUrl + " " + width + "w";
        return new ImageView(id, type, url, srcSet, width, height, alt, illustrative, credit);
    }
}
