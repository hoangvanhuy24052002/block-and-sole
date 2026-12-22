package com.blockandsole.order;

import com.blockandsole.order.OrderApi.TaxView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Requests and responses of the staff order screens (spec sections 11 and 14). */
public final class OrderAdminApi {

    private OrderAdminApi() {
    }

    public record Page<T>(List<T> items, int page, int pageSize, long total) {
    }

    /** One line of the order list. */
    public record OrderRow(String orderNumber, String status, String paymentStatus, String deliveryMethod,
                           String customerName, String email, boolean guest, int itemCount, BigDecimal total,
                           BigDecimal refundedTotal, String pickupStore, Instant createdAt) {
    }

    /** How many orders wait at each step (the queue tabs). */
    public record Queue(long toPick, long picking, long toShip, long readyForPickup, long shipped) {
    }

    public record Customer(Long userId, String firstName, String lastName, String email, String phone) {
    }

    public record Store(long id, String name, String city) {
    }

    public record Item(long id, String sku, String productName, String brandName, String colourway, String sizeLabel,
                       int quantity, int shipped, BigDecimal unitPrice, BigDecimal discount, BigDecimal lineTotal,
                       int cancelledQuantity) {
    }

    public record ShipmentItem(long itemId, String sku, String productName, String sizeLabel, int quantity) {
    }

    public record Shipment(long id, String carrier, String carrierName, String trackingNumber, String trackingUrl,
                           String status, Instant shippedAt, Instant deliveredAt, String createdBy,
                           List<ShipmentItem> items) {
    }

    /**
     * {@code giftCardAmount}: the part that went back to the order's gift card (the rest to the card).
     * {@code status}: PENDING, SUCCEEDED, or FAILED when the provider refused it until the retries ran out.
     */
    public record Refund(long id, BigDecimal amount, BigDecimal giftCardAmount, String reason, String note, String status,
                         Instant createdAt, String createdBy) {
    }

    public record Note(long id, String body, String author, Instant createdAt) {
    }

    /** {@code field}: ORDER or PAYMENT. */
    public record Event(String field, String fromStatus, String toStatus, String note, String by, Instant at) {
    }

    /** What this staff member may do to the order now; the server checks again on every action. */
    public record Actions(boolean start, boolean pack, boolean ship, boolean shipmentStatus, boolean ready,
                          boolean collect, boolean cancel, boolean refund, boolean note, boolean cancelItems) {
    }

    public record OrderView(String orderNumber, String status, String paymentStatus, String deliveryMethod,
                            Customer customer, List<String> shippingAddress, Store pickupStore, List<Item> items,
                            BigDecimal subtotal, BigDecimal discount, String couponCode, String promotionName,
                            BigDecimal promotionDiscount, BigDecimal shipping,
                            List<TaxView> taxes, BigDecimal tax, BigDecimal total, String giftCardLast4,
                            BigDecimal giftCardAmount, BigDecimal refundedTotal,
                            BigDecimal refundable, String currency, Instant createdAt, Instant paidAt,
                            List<Shipment> shipments, List<Refund> refunds, List<Note> notes, List<Event> history,
                            Actions actions, String exchangeFor, boolean heldForReturn, int rewardPoints,
                            BigDecimal rewardDiscount, Integer pointsEarned) {
    }

    // --- requests -------------------------------------------------------------------------------

    public record LineQuantity(@NotNull Long itemId, @NotNull @Min(1) @Max(10) Integer quantity) {
    }

    public record ShipInput(
            @NotBlank @Pattern(regexp = "CANADA_POST|PUROLATOR|UPS|FEDEX|DHL|OTHER", message = "Choose a carrier.")
            String carrier,
            @NotBlank @Pattern(regexp = "[A-Za-z0-9-]{4,60}", message = "Use 4 to 60 letters, digits or dashes.")
            String trackingNumber,
            @Size(max = 500) @Pattern(regexp = "https://\\S+", message = "Use a link that starts with https://.")
            String trackingUrl,
            @NotEmpty(message = "Choose at least one item for this box.") List<@Valid LineQuantity> items) {
    }

    public record ShipmentStatusInput(
            @NotBlank @Pattern(regexp = "OUT_FOR_DELIVERY|DELIVERED", message = "Choose a status.") String status) {
    }

    public record CollectInput(
            @NotNull @AssertTrue(message = "Check the customer's name against the order first.") Boolean identityChecked) {
    }

    public record CancelInput(
            @NotBlank(message = "Give the reason the customer will see.") @Size(min = 5, max = 300) String reason) {
    }

    public record RefundInput(
            @NotNull @DecimalMin(value = "0.01", message = "Enter an amount above zero.") @Digits(integer = 10, fraction = 2)
            BigDecimal amount,
            /* The order's refundedTotal when staff opened the dialog: the same refund sent twice no longer matches (D143). */
            @NotNull @DecimalMin("0") @Digits(integer = 10, fraction = 2) BigDecimal refundedSoFar,
            @NotBlank @Pattern(regexp = "PRICE_ADJUSTMENT|DAMAGED|LATE_DELIVERY|MISSING_ITEM|GOODWILL|OTHER",
                    message = "Choose a reason.") String reason,
            @Size(max = 500) String note,
            List<@Valid LineQuantity> items) {
    }

    public record CancelItemsInput(
            @NotEmpty(message = "Choose at least one item to cancel.") List<@Valid LineQuantity> items,
            @NotBlank(message = "Give the reason the customer will see.") @Size(min = 5, max = 300) String reason) {
    }

    public record NoteInput(@NotBlank(message = "Write the note.") @Size(max = 1000) String body) {
    }
}
