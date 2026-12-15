package com.blockandsole.wishlist;

import com.blockandsole.catalog.ImageView;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Request and response bodies of the wishlist API. */
public final class WishlistApi {

    private WishlistApi() {
    }

    /** A colour to save, optionally in one size ({@code sku}). */
    public record AddItemRequest(@NotBlank @Size(max = 40) String styleCode, @Size(max = 60) String sku) {
    }

    /**
     * {@code state}: AVAILABLE, SIZE_SOLD_OUT (the saved size), SOLD_OUT (every size), COMING_SOON, or
     * UNAVAILABLE (no longer sold; no link or price is shown).
     */
    public record WishlistItem(long id, String slug, String name, String brand, String colourway, String styleCode,
                               String sku, String size, BigDecimal price, BigDecimal regularPrice, int discountPercent,
                               String currency, String state, ImageView image, Instant addedAt) {
    }

    public record WishlistView(List<WishlistItem> items, int limit) {
    }
}
