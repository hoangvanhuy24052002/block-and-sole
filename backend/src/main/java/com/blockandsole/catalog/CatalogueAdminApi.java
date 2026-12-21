package com.blockandsole.catalog;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/** Shapes of the admin brand and category API. */
public final class CatalogueAdminApi {

    static final String SLUG = "^[a-z0-9]+(-[a-z0-9]+)*$";
    static final String SLUG_MESSAGE = "Use lower-case letters, digits and single hyphens.";

    private CatalogueAdminApi() {
    }

    // --- brands ---------------------------------------------------------------------------------

    /**
     * A brand as admins see it. {@code productCount} counts every product of the brand,
     * {@code liveProductCount} only those shoppers can see now.
     */
    public record AdminBrand(long id, String slug, String name, String description, boolean featured, boolean active,
                             long productCount, long liveProductCount, BrandLogo logo, long version, Instant updatedAt) {
    }

    /** A brand logo, stored like product images. {@code permission} records who allowed us to show it. */
    public record BrandLogo(String url, int width, int height, String permission) {
    }

    public record BrandPage(List<AdminBrand> items, int page, int pageSize, long total) {
    }

    /** Create, or update when {@code version} is given (required for updates). */
    public record BrandInput(@NotBlank @Size(max = 120) String name,
                             @NotBlank @Size(max = 80) @Pattern(regexp = SLUG, message = SLUG_MESSAGE) String slug,
                             @Size(max = 1000) String description,
                             boolean featured,
                             boolean active,
                             @PositiveOrZero Long version) {
    }

    /** What the audit log keeps of a brand. */
    record BrandSnapshot(String name, String slug, String description, boolean featured, boolean active) {
    }

    // --- categories -----------------------------------------------------------------------------

    /**
     * One category; the tree is a flat list in display order (each department, then its sub-categories).
     * {@code productCount} counts products filed directly in it.
     */
    public record AdminCategory(long id, Long parentId, String slug, String path, String name, String description,
                                int position, boolean featured, boolean active, long productCount, int childCount,
                                long version, Instant updatedAt, String nameFr, String descriptionFr) {
    }

    /** {@code nameFr} and {@code descriptionFr}: optional French (D112); empty shows the English. */
    public record CategoryInput(@NotBlank @Size(max = 120) String name,
                                @NotBlank @Size(max = 80) @Pattern(regexp = SLUG, message = SLUG_MESSAGE) String slug,
                                Long parentId,
                                @Size(max = 1000) String description,
                                boolean featured,
                                boolean active,
                                @PositiveOrZero Long version,
                                @Size(max = 120) String nameFr,
                                @Size(max = 1000) String descriptionFr) {
    }

    public enum Direction { UP, DOWN }

    public record MoveInput(@NotNull Direction direction) {
    }

    record CategorySnapshot(String name, String slug, String path, Long parentId, String description, int position,
                            boolean featured, boolean active, String nameFr, String descriptionFr) {
    }

    /** Optimistic-lock token for deletes. */
    public record VersionInput(@NotNull @PositiveOrZero Long version) {
    }
}
