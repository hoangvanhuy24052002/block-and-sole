package com.blockandsole.cart;

import com.blockandsole.catalog.ImageView;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;

/** Request and response bodies of the bag (cart) API. Prices are always worked out by the server. */
public final class CartApi {

    private CartApi() {
    }

    /** Adds {@code quantity} of one size. Adding a size already in the bag raises its quantity. */
    public record AddItemRequest(@NotBlank @Size(max = 60) String sku,
                                 @Min(1) @Max(CartService.MAX_QUANTITY) Integer quantity) {
        public int quantityOrOne() {
            return quantity == null ? 1 : quantity;
        }
    }

    /** Changes a line. Every field is optional; {@code sku} switches size or colour of the same product. */
    public record UpdateItemRequest(@Min(1) @Max(CartService.MAX_QUANTITY) Integer quantity,
                                    @Size(max = 60) String sku, Boolean savedForLater) {
    }

    /**
     * One line. {@code state}: AVAILABLE; NOT_ENOUGH_STOCK (fewer left than the quantity, see
     * {@code maxQuantity}); SOLD_OUT; UNAVAILABLE (no longer sold: no link or price). {@code remaining}
     * is set only when few are left. {@code priceSeen} is the unit price when the customer last changed
     * the line, so the bag can explain a price change.
     */
    public record CartLine(long id, String sku, String size, String sizeSystem, String width, String slug, String name,
                           String brand, String colourway, String styleCode, ImageView image, BigDecimal unitPrice,
                           BigDecimal regularPrice, int discountPercent, BigDecimal priceSeen, BigDecimal lineTotal,
                           int quantity, int maxQuantity, Integer remaining, String state, boolean savedForLater) {

        /** The same line in another state (a release that cannot be bought now, D81). */
        public CartLine withState(String newState) {
            return new CartLine(id, sku, size, sizeSystem, width, slug, name, brand, colourway, styleCode, image, unitPrice,
                    regularPrice, discountPercent, priceSeen, lineTotal, quantity, maxQuantity, remaining, newState,
                    savedForLater);
        }
    }

    /**
     * The bag. Totals cover lines in the bag (not saved for later) that can be bought. {@code notice}
     * explains something the server did, e.g. MERGE_CAPPED when quantities were capped while combining
     * bags at sign-in. {@code discount} is the coupon's; {@code shipping} is standard delivery (after the free
     * threshold and any free-shipping code); {@code estimatedTotal} is before tax, which needs a destination.
     */
    public record CartView(List<CartLine> items, List<CartLine> savedForLater, int itemCount, BigDecimal subtotal,
                           BigDecimal savings, String currency, boolean readyForCheckout, String notice,
                           int maxQuantity, int maxLines, CouponView coupon, BigDecimal discount, BigDecimal shipping,
                           BigDecimal shippingDiscount, BigDecimal freeShippingRemaining, BigDecimal estimatedTotal,
                           PromotionView promotion, BigDecimal couponDiscount, RewardView reward) {
    }

    /**
     * Points on the bag (rewards members only; null for guests). {@code requested} is what the customer chose,
     * {@code points} what the bag takes now ({@code discount} off), {@code maxPoints} the most it can take
     * (the balance and the share of the merchandise points may pay). Points go in steps of {@code stepPoints},
     * each worth {@code stepValue}. {@code freeShipping}: the level made standard delivery free.
     */
    public record RewardView(String level, int balance, int requested, int points, BigDecimal discount, int maxPoints,
                             int stepPoints, BigDecimal stepValue, boolean freeShipping) {
    }

    /** Points to spend on the bag; 0 for none. */
    public record RewardRequest(@jakarta.validation.constraints.NotNull @jakarta.validation.constraints.Min(0)
                                @jakarta.validation.constraints.Max(1_000_000) Integer points) {
    }

    /** The automatic promotion on the bag. {@code discount} is zero for a free-delivery offer. */
    public record PromotionView(String name, BigDecimal discount) {
    }

    /** A code to put on the bag. */
    public record CouponRequest(@NotBlank @Size(max = 40) String code) {
    }

    /**
     * The bag's coupon. {@code problem} is set when it gives nothing right now: NOT_ELIGIBLE, MIN_SPEND
     * ({@code amount} still to spend), NEEDS_MORE_ITEMS ({@code amount} items to add), EXPIRED, NOT_STARTED,
     * INACTIVE, USED_UP, SIGN_IN_REQUIRED or LIMIT_REACHED.
     */
    public record CouponView(String code, String description, String problem, BigDecimal amount) {
    }

    /** One tax on the estimate; {@code rate} is a fraction (0.13 is 13%). */
    public record TaxView(String type, BigDecimal rate, BigDecimal amount) {
    }

    /** Delivery and tax for a destination province, worked out by the server. */
    public record EstimateView(String province, String delivery, BigDecimal subtotal, BigDecimal discount,
                               BigDecimal shipping, BigDecimal shippingDiscount, List<TaxView> taxes, BigDecimal tax,
                               BigDecimal total, BigDecimal freeShippingRemaining, PromotionView promotion,
                               BigDecimal couponDiscount, BigDecimal rewardDiscount, boolean shippingPerk) {
    }
}
