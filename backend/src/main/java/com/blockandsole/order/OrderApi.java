package com.blockandsole.order;

import java.math.BigDecimal;
import java.time.Instant;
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
                           List<NewLine> lines, List<NewTax> taxes) {
    }

    /** A placed (or, for a repeated request, existing) order. {@code providerRef} is set once payment started. */
    public record Placed(long id, String orderNumber, String status, String paymentStatus, BigDecimal total,
                         String currency, String email, Instant expiresAt, String providerRef) {
    }

    public record ItemView(String sku, String name, String brand, String colourway, String size, int quantity,
                           BigDecimal unitPrice, BigDecimal discount, BigDecimal lineTotal) {
    }

    public record TaxView(String type, BigDecimal rate, BigDecimal amount) {
    }

    /** An order as its owner sees it. {@code address} is empty for pickup; {@code pickupStore} is set instead. */
    public record OrderView(String orderNumber, String status, String paymentStatus, String email, String firstName,
                            String deliveryMethod, List<String> address, String pickupStore, List<ItemView> items,
                            BigDecimal subtotal, BigDecimal discount, String couponCode, BigDecimal shipping,
                            List<TaxView> taxes, BigDecimal tax, BigDecimal total, String currency, Instant createdAt,
                            Instant paidAt, Instant expiresAt) {
    }
}
