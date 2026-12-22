package com.blockandsole.returns;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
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

/** What the returns feature takes in and gives out (spec sections 11 and 15). Amounts are always the server's. */
public final class ReturnApi {

    private ReturnApi() {
    }

    static final String ORDER_NUMBER = "^\\s*[Bb][Ss]-[0-9A-Za-z]{8}\\s*$";

    // --- customer --------------------------------------------------------------------------------

    /** Another size of the same colourway the customer can ask for instead. */
    public record SizeOption(String sku, String size, boolean available) {
    }

    /**
     * One order line and how many of its units can still be returned. {@code paidPerUnit}: what one unit cost
     * after discounts, with its share of tax (an estimate of the refund; staff confirm it after inspection).
     */
    public record OptionItem(long orderItemId, String name, String brand, String colourway, String size, int quantity,
                             int returnable, BigDecimal paidPerUnit, List<SizeOption> exchangeSizes) {
    }

    public record ReturnSummary(String returnNumber, String orderNumber, String type, String status, int units,
                                BigDecimal refundAmount, Instant createdAt) {
    }

    /**
     * Whether the order can be returned now. {@code notEligibleReason} explains a no in words;
     * {@code deadline} is the last moment of the return window (delivery or pickup plus the window).
     */
    public record Options(String orderNumber, boolean eligible, String notEligibleReason, Instant deliveredAt,
                          Instant deadline, int windowDays, List<OptionItem> items, List<ReturnSummary> returns) {
    }

    public record ReturnItemView(long id, String name, String brand, String colourway, String size, int quantity,
                                 String exchangeSize, String condition, String inspectionNote, BigDecimal refundAmount,
                                 String refundNote) {
    }

    /** {@code note} for the customer (a rejection reason, or what happened at inspection). */
    public record ReturnEvent(String status, String note, Instant at) {
    }

    /**
     * A return as its owner sees it. {@code returnAddress}: where mailed returns go (from Settings), or null
     * when not set; {@code replacementOrderNumber}: the free order that sends the new size of an exchange.
     */
    public record ReturnView(String returnNumber, String orderNumber, String type, String method, String reason,
                             String comment, String status, String decisionNote, List<ReturnItemView> items,
                             BigDecimal refundAmount, boolean deliveryRefunded, String replacementOrderNumber,
                             String returnAddress, Instant createdAt, List<ReturnEvent> history) {
    }

    public record ReturnPage(List<ReturnSummary> items, int page, int pageSize, long total) {
    }

    public record NewItem(@NotNull Long orderItemId, @NotNull @Min(1) @Max(10) Integer quantity,
                          @Size(max = 60) String exchangeSku) {
    }

    public record NewReturn(
            @NotBlank @Pattern(regexp = "RETURN|EXCHANGE", message = "Choose a refund or an exchange.") String type,
            @NotBlank @Pattern(regexp = "MAIL|STORE", message = "Choose how the items come back.") String method,
            @NotBlank @Pattern(regexp = "TOO_SMALL|TOO_BIG|CHANGED_MIND|NOT_AS_DESCRIBED|DAMAGED|WRONG_ITEM|OTHER",
                    message = "Choose a reason.") String reason,
            @Size(max = 500, message = "Use at most 500 characters.") String comment,
            @NotEmpty(message = "Choose at least one item.") @Size(max = 20) List<@Valid NewItem> items) {
    }

    /** A guest finds the order with its number and email (the Track order entry point, D41). */
    public record GuestLookup(@NotBlank @Pattern(regexp = ORDER_NUMBER, message = "Enter an order number like BS-7K2M9QXA.")
                              String orderNumber,
                              @NotBlank @Email @Size(max = 254) String email) {
    }

    public record GuestReturn(@NotBlank @Pattern(regexp = ORDER_NUMBER, message = "Enter an order number like BS-7K2M9QXA.")
                              String orderNumber,
                              @NotBlank @Email @Size(max = 254) String email,
                              @NotNull @Valid NewReturn request) {
    }

    // --- staff -----------------------------------------------------------------------------------

    public record AdminRow(String returnNumber, String orderNumber, String type, String method, String status,
                           String reason, String customerName, String email, boolean guest, int units,
                           BigDecimal refundAmount, Instant createdAt) {
    }

    public record AdminPage(List<AdminRow> items, int page, int pageSize, long total) {
    }

    /** Returns waiting at each step, for the tabs. */
    public record Counts(long requested, long approved, long received, long completed, long rejected) {
    }

    /**
     * One returned line for staff. {@code maxRefund}: what was paid for these units, less earlier refunds of them (the most that can go back);
     * {@code suggestedRefund}: that amount, lowered if the order has less left to refund.
     */
    public record AdminItem(long id, long orderItemId, String sku, String name, String brand, String colourway,
                            String size, int quantity, String exchangeSku, String exchangeSize, String condition,
                            String inspectionNote, BigDecimal maxRefund, BigDecimal suggestedRefund,
                            BigDecimal refundAmount, String refundNote) {
    }

    public record AdminEvent(String fromStatus, String toStatus, String note, String by, Instant at) {
    }

    /** What this staff member may do now; the server checks again on every action. */
    public record Actions(boolean approve, boolean reject, boolean receive, boolean refund) {
    }

    public record Location(long id, String name, String type) {
    }

    /**
     * A return for staff. {@code deliveryRefund}: the delivery charge with its tax that goes back with the
     * refund (only when the reason is our fault and it was not refunded before; else 0).
     * {@code orderRefundable}: what is left to refund on the whole order.
     */
    public record AdminView(String returnNumber, String orderNumber, String type, String method, String reason,
                            String comment, String status, String decisionNote, String customerName, String email,
                            boolean guest, List<AdminItem> items, BigDecimal deliveryRefund, BigDecimal orderRefundable,
                            BigDecimal refundAmount, boolean deliveryRefunded, String replacementOrderNumber,
                            String replacementStatus, Location receivedAt, Location assignedStore,
                            List<Location> locations, Instant createdAt, List<AdminEvent> history, Actions actions) {
    }

    public record RejectInput(
            @NotBlank(message = "Give the reason the customer will see.") @Size(min = 5, max = 300) String reason) {
    }

    public record Inspection(@NotNull Long returnItemId,
                             @NotBlank @Pattern(regexp = "SELLABLE|NOT_SELLABLE|REFUSED", message = "Choose a condition.")
                             String condition,
                             @Size(max = 300) String note) {
    }

    /** {@code locationId}: where the parcel arrived; store staff always receive at their own store. */
    public record ReceiveInput(Long locationId, @NotEmpty List<@Valid Inspection> items) {
    }

    public record ItemRefund(@NotNull Long returnItemId,
                             @NotNull @DecimalMin(value = "0.00", message = "Enter 0 or more.") @Digits(integer = 10, fraction = 2)
                             BigDecimal amount,
                             @Size(max = 300) String note) {
    }

    public record RefundInput(@NotEmpty List<@Valid ItemRefund> items) {
    }
}
