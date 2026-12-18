package com.blockandsole.release;

import com.blockandsole.catalog.ImageView;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Request and response bodies for releases and "Notify me" (D81–D86). */
public final class ReleaseApi {

    private ReleaseApi() {
    }

    // --- storefront --------------------------------------------------------------------------

    /** One release on the calendar. {@code status}: UPCOMING, AVAILABLE, SOLD_OUT, DELAYED or CANCELLED. */
    public record CalendarItem(String slug, String productName, String brand, String colourway, String styleCode,
                               ImageView image, BigDecimal price, String currency, Instant releaseAt, String status,
                               boolean membersOnly, int purchaseLimit, String note, String method,
                               Instant entryOpensAt, String drawPhase) {
    }

    public record CalendarPage(List<CalendarItem> items, int page, int pageSize, long total) {
    }

    /**
     * One colourway's release as this visitor sees it. {@code opensAt} is when they may buy (earlier for Elite
     * Collectors, {@code earlyAccess}); {@code reason} why they cannot now (NOT_OPEN, DELAYED, CANCELLED,
     * MEMBERS_ONLY, OVER_LIMIT, SOLD_OUT, DRAW); {@code bought} pairs already ordered by this account. For a
     * draw ({@code method} DRAW): {@code drawPhase} NOT_OPEN, OPEN, DRAWING, RESULTS or CLOSED, and the
     * customer's own {@code entry}.
     */
    public record ColourwayRelease(String styleCode, String status, Instant releaseAt, Instant opensAt,
                                   boolean earlyAccess, boolean canBuy, String reason, boolean membersOnly,
                                   int purchaseLimit, int bought, boolean reminderSet, String note, String method,
                                   Instant entryOpensAt, String drawPhase, DrawService.MyEntry entry) {
    }

    /** Entering a draw, or changing the size of an entry. */
    public record EnterDraw(@NotBlank @Size(max = 60) String sku) {
    }

    /** Release state of a product's colourways, and the sizes this customer asked to hear about. */
    public record ProductReleaseView(List<ColourwayRelease> releases, List<String> restockAlerts, Instant serverTime) {
    }

    /** A "Notify me" the customer is waiting on. {@code kind}: RELEASE or RESTOCK (then {@code sku}, {@code size}). */
    public record Alert(long id, String kind, String slug, String productName, String brand, String colourway,
                        String styleCode, String sku, String size, ImageView image, Instant releaseAt, String status,
                        Instant createdAt) {
    }

    public record AlertList(List<Alert> items) {
    }

    // --- admin ---------------------------------------------------------------------------------

    /**
     * A release for staff. {@code state} is what staff set (SCHEDULED, DELAYED, CANCELLED), {@code status} what
     * customers see. {@code earlyMinutes} null follows the setting ({@code effectiveEarlyMinutes}).
     */
    public record AdminRelease(long id, long productId, String productName, String productStatus, String brand,
                               String colourway, String styleCode, ImageView image, BigDecimal price, Instant releaseAt,
                               String state, String status, int purchaseLimit, boolean membersOnly,
                               Integer earlyMinutes, int effectiveEarlyMinutes, String note, long reminders,
                               long pairsOrdered, boolean opened, int version, String method, Instant entryOpensAt,
                               String drawPhase, Instant drawnAt, Instant drawClosedAt) {
    }

    public record AdminReleasePage(List<AdminRelease> items, int page, int pageSize, long total) {
    }

    /** {@code method} FIRST_COME (default) or DRAW; a draw needs {@code entryOpensAt} before {@code releaseAt}. */
    public record CreateRelease(@NotBlank @Size(max = 40) String styleCode, @NotNull Instant releaseAt,
                                @Min(1) @Max(10) int purchaseLimit, boolean membersOnly,
                                @Min(0) @Max(1440) Integer earlyMinutes, String method, Instant entryOpensAt) {
    }

    /** Editing a delayed release with a new time puts it back on the calendar (rescheduled). */
    public record UpdateRelease(@NotNull Instant releaseAt, @Min(1) @Max(10) int purchaseLimit, boolean membersOnly,
                                @Min(0) @Max(1440) Integer earlyMinutes, @NotNull Integer version, String method,
                                Instant entryOpensAt) {
    }

    /** Delay or cancel, with a note customers read. */
    public record ChangeState(@Size(max = 300) String note, @NotNull Integer version) {
    }

    /** A colourway staff can make a release of. */
    public record ColourwayOption(long colourwayId, String styleCode, String productName, String brand, String colourway,
                                  String productStatus, ImageView image) {
    }
}
