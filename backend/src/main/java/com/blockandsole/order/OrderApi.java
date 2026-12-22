package com.blockandsole.order;

import java.math.BigDecimal;
import java.time.Instant;
import com.blockandsole.shipping.ShipmentService.ShipmentView;
import java.util.List;

/** What the order feature takes in and gives out. Totals are always the server's. */
public final class OrderApi {

    private OrderApi() {
    }

    /** One priced line for a new order, with the product details copied onto it. */
    public record NewLine(long variantId, String sku, String productName, String brandName, String colourway,
                          String sizeLabel, String taxCategory, BigDecimal unitPrice, int quantity,
                          BigDecimal lineSubtotal, BigDecimal discount) {
    }

    public record NewTax(String type, BigDecimal rate, BigDecimal amount) {
    }

    /** Everything needed to place an order; built by checkout from the bag and the pricing engine. */
    public record NewOrder(String ownerKey, String idempotencyKey, Long userId, Long cartId, String guestTokenHash,
                           String email, String firstName, String lastName, String phone, String deliveryMethod,
                           String line1, String line2, String city, String province, String postalCode,
                           Long pickupLocationId, String taxProvince, BigDecimal subtotal, BigDecimal discount,
                           BigDecimal shipping, BigDecimal tax, BigDecimal total, Long couponId, String couponCode,
                           List<NewLine> lines, List<NewTax> taxes, Long promotionId, String promotionName,
                           BigDecimal promotionDiscount, Long giftCardId, BigDecimal giftCardAmount, int rewardPoints,
                           BigDecimal rewardDiscount, String detailsHash) {
    }

    /**
     * A placed (or, for a repeated request, existing) order. {@code providerRef} is set once payment started.
     * {@code amountDue} is what the card pays: the total minus the gift card part.
     */
    public record Placed(long id, String orderNumber, String status, String paymentStatus, BigDecimal total,
                         String currency, String email, Instant expiresAt, String providerRef, BigDecimal amountDue) {
    }

    /**
     * {@code productSlug} links back to the product (and its reviews); null once the product is gone.
     * {@code cancelledQuantity}: units of the line cancelled before packing (Phase 11).
     */
    public record ItemView(String sku, String name, String brand, String colourway, String size, int quantity,
                           BigDecimal unitPrice, BigDecimal discount, BigDecimal lineTotal, String productSlug,
                           int cancelledQuantity) {
    }

    /** One change on the order timeline. {@code field} is ORDER or PAYMENT. */
    public record HistoryView(String field, String status, Instant at, String note) {
    }

    /** A row in the customer's order list. */
    public record OrderSummary(String orderNumber, String status, String paymentStatus, Instant createdAt,
                               BigDecimal total, String currency, int itemCount, String firstItem) {
    }

    public record OrderPage(List<OrderSummary> items, int page, int pageSize, long total) {
    }

    public record TaxView(String type, BigDecimal rate, BigDecimal amount) {
    }

    /**
     * An order as its owner sees it. {@code address} is empty for pickup; {@code pickupStore} is set instead.
     * {@code cancellable}: the customer may still cancel (until packed). {@code invoiceAvailable}: it was paid.
     * {@code exchangeFor}: the return number when this order is the free replacement of an exchange;
     * {@code heldForReturn}: that replacement waits until the returned pair arrives.
     */
    /**
     * An order as its customer sees it. {@code discount} includes points: {@code rewardPoints} spent took off
     * {@code rewardDiscount}. {@code pointsEarned}: points posted for it (net of refunds), null until delivered or
     * collected, and for guests.
     */
    public record OrderView(String orderNumber, String status, String paymentStatus, String email, String firstName,
                            String deliveryMethod, List<String> address, String pickupStore, List<ItemView> items,
                            BigDecimal subtotal, BigDecimal discount, String couponCode, String promotionName,
                            BigDecimal promotionDiscount, BigDecimal shipping,
                            List<TaxView> taxes, BigDecimal tax, BigDecimal total, String giftCardLast4,
                            BigDecimal giftCardAmount, String currency, Instant createdAt,
                            Instant paidAt, Instant expiresAt, Instant cancelledAt, boolean cancellable,
                            boolean invoiceAvailable, List<HistoryView> history, List<ShipmentView> shipments,
                            String exchangeFor, boolean heldForReturn, int rewardPoints, BigDecimal rewardDiscount,
                            Integer pointsEarned) {
    }
}
