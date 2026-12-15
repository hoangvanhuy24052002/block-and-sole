package com.blockandsole.shared.storage;

import java.util.List;

/**
 * Where image files live. PostgreSQL keeps the details (key, URL, size); implementations keep bytes.
 * Callers pass bytes that {@link ImageInspector} has already checked and stripped of metadata.
 */
public interface StorageService {

    StorageProvider provider();

    /** Stores the bytes under {@code key}; storing identical content twice is harmless. */
    StoredFile store(String key, byte[] bytes, ImageFormat format);

    /** Reads the stored original back, for verification jobs. */
    byte[] read(String key);

    void delete(String key);

    /** Public URL of the original. */
    String url(String key);

    /** Public URL of a copy {@code width} pixels wide. Only valid for widths below the original width. */
    String url(String key, int width);

    /**
     * A ready {@code srcset}: every configured width smaller than the original, then the original.
     * Storage implementations must provide a copy for each width below the original width.
     */
    default String srcSet(String key, int originalWidth, List<Integer> widths) {
        StringBuilder out = new StringBuilder();
        for (int w : widths) {
            if (w >= originalWidth) {
                break;
            }
            out.append(url(key, w)).append(' ').append(w).append("w, ");
        }
        return out.append(url(key)).append(' ').append(originalWidth).append('w').toString();
    }

    record StoredFile(StorageProvider provider, String key, String url) {
    }
}
