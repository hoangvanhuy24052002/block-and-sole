package com.blockandsole.inventory;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Request and response shapes of the inventory admin (Phase 8). */
public final class InventoryAdminApi {

    private InventoryAdminApi() {
    }

    public record Page<T>(List<T> items, int page, int pageSize, long total) {
    }

    public record Version(@NotNull @PositiveOrZero Long version) {
    }

    // --- stock ----------------------------------------------------------------------------------

    /** Units at one location. Available = on hand minus reserved for checkouts. */
    public record Level(long locationId, int onHand, int reserved, int available) {
    }

    /**
     * One size with its stock everywhere. {@code status} is OUT, LOW or OK from the units available at all active
     * locations, and only for sizes that can be sold (live product, active colour and size); otherwise null.
     */
    public record StockRow(long variantId, String sku, long productId, String productName, String productStatus,
                           String brandName, String colourName, String styleCode, String sizeLabel, boolean active,
                           String thumbnailUrl, List<Level> levels, int onHand, int reserved, int available,
                           String status) {
    }

    public record Alerts(int threshold, int low, int out) {
    }

    /** Totals per location. {@code stockValue} is units on hand at cost, only for staff with cost access. */
    public record LocationTotals(long locationId, String code, String name, String type, boolean shipsOnline,
                                 int skus, int onHand, int reserved, int available, BigDecimal stockValue) {
    }

    public record StockReport(List<LocationTotals> locations, Alerts alerts, int inTransit, int onOrder,
                              BigDecimal stockValue, boolean costVisible) {
    }

    public enum AdjustMode { ADD, REMOVE, SET }

    public record AdjustInput(@NotNull Long variantId,
                              @NotNull Long locationId,
                              @NotNull AdjustMode mode,
                              @NotNull @Min(0) @Max(99999) Integer quantity,
                              @NotNull @Pattern(regexp = "^(COUNT|DAMAGED|LOST|FOUND|OTHER)$") String reason,
                              @Size(max = 300) String note) {
    }

    public record MovementRow(long id, Instant createdAt, long variantId, String sku, String productName,
                              String colourName, String sizeLabel, long locationId, String locationName,
                              int onHandChange, int reservedChange, String reason, String adjustmentReason,
                              String note, String reference, String userName) {
    }

    // --- locations ------------------------------------------------------------------------------

    public record LocationView(long id, String code, String name, String type, boolean shipsOnline, String city,
                               String province, boolean active, int onHand, int reserved, long version) {
    }

    public record LocationInput(@NotBlank @Size(max = 20) @Pattern(regexp = "^[A-Z0-9]+(-[A-Z0-9]+)*$",
                                        message = "Use capital letters, digits and single hyphens, for example ST-MTL-01.") String code,
                                @NotBlank @Size(max = 120) String name,
                                @NotNull @Pattern(regexp = "^(WAREHOUSE|STORE)$") String type,
                                boolean shipsOnline,
                                @Size(max = 80) String city,
                                @Pattern(regexp = "^$|^(AB|BC|MB|NB|NL|NS|NT|NU|ON|PE|QC|SK|YT)$", message = "Choose a province.") String province,
                                boolean active,
                                @PositiveOrZero Long version) {
    }

    // --- transfers ------------------------------------------------------------------------------

    public record LineInput(@NotNull Long variantId, @NotNull @Min(1) @Max(99999) Integer quantity) {
    }

    public record TransferInput(@NotNull Long fromLocationId,
                                @NotNull Long toLocationId,
                                @Size(max = 500) String note,
                                @NotEmpty @Size(max = 200) List<@Valid LineInput> lines,
                                @PositiveOrZero Long version) {
    }

    public record TransferRow(long id, String number, long fromLocationId, String fromName, long toLocationId,
                              String toName, String status, int lines, int units, Instant createdAt, Instant sentAt,
                              Instant receivedAt) {
    }

    /** {@code availableAtSource} helps fill a draft; null once sent. */
    public record TransferLine(long id, long variantId, String sku, String productName, String colourName,
                               String sizeLabel, int quantity, Integer receivedQuantity, Integer availableAtSource) {
    }

    public record TransferView(long id, String number, long fromLocationId, String fromName, long toLocationId,
                               String toName, String status, String note, List<TransferLine> lines,
                               String createdBy, Instant createdAt, String sentBy, Instant sentAt,
                               String receivedBy, Instant receivedAt, long version) {
    }

    public record ReceiveLine(@NotNull Long lineId, @NotNull @Min(0) @Max(99999) Integer quantity) {
    }

    public record ReceiveInput(@NotEmpty @Size(max = 200) List<@Valid ReceiveLine> lines, @NotNull @PositiveOrZero Long version) {
    }

    // --- suppliers and purchase orders ----------------------------------------------------------

    public record SupplierView(long id, String name, String contactName, String email, String phone, String address,
                               Integer leadTimeDays, String notes, boolean active, int openOrders, int orders,
                               long version) {
    }

    public record SupplierInput(@NotBlank @Size(max = 120) String name,
                                @Size(max = 120) String contactName,
                                @Email @Size(max = 254) String email,
                                @Size(max = 40) String phone,
                                @Size(max = 300) String address,
                                @Min(0) @Max(365) Integer leadTimeDays,
                                @Size(max = 1000) String notes,
                                boolean active,
                                @PositiveOrZero Long version) {
    }

    public record PoLineInput(@NotNull Long variantId,
                              @NotNull @Min(1) @Max(99999) Integer quantity,
                              @DecimalMin("0.00") @Digits(integer = 8, fraction = 2) BigDecimal unitCost) {
    }

    public record PurchaseOrderInput(@NotNull Long supplierId,
                                     @NotNull Long locationId,
                                     LocalDate expectedOn,
                                     @Size(max = 500) String note,
                                     @NotEmpty @Size(max = 200) List<@Valid PoLineInput> lines,
                                     @PositiveOrZero Long version) {
    }

    public record PurchaseOrderRow(long id, String number, long supplierId, String supplierName, long locationId,
                                   String locationName, String status, LocalDate expectedOn, int lines,
                                   int unitsOrdered, int unitsReceived, BigDecimal totalCost, Instant createdAt,
                                   Instant sentAt) {
    }

    /** {@code unitCost} and totals are null for staff without cost access. */
    public record PurchaseOrderLine(long id, long variantId, String sku, String productName, String colourName,
                                    String sizeLabel, int quantityOrdered, int quantityReceived, BigDecimal unitCost) {
    }

    public record PurchaseOrderView(long id, String number, long supplierId, String supplierName, String supplierEmail,
                                    long locationId, String locationName, String status, LocalDate expectedOn,
                                    String note, List<PurchaseOrderLine> lines, BigDecimal totalCost,
                                    boolean costVisible, String createdBy, Instant createdAt, Instant sentAt,
                                    Instant receivedAt, Instant cancelledAt, long version) {
    }
}
