package com.blockandsole.pricing;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Admin screens for coupons and automatic promotions (spec sections 12 and 14). Both share the same rules:
 * a type (PERCENT, FIXED, FREE_SHIPPING, BUY_X_GET_Y), dates, minimum spend, members-only and items they
 * apply to or never apply to. Either can be kept for a rewards level and up; a promotion can open early for a
 * level and up (D80).
 */
public final class OfferAdminApi {

    private OfferAdminApi() {
    }

    public static final String TYPES = "PERCENT|FIXED|FREE_SHIPPING|BUY_X_GET_Y";
    /** Rewards levels an offer can be kept for (D80). */
    public static final String LEVELS = "STARTER|STREET|GOLD|ELITE";

    public record TargetInput(@NotNull @Pattern(regexp = "PRODUCT|BRAND|CATEGORY") String type, @NotNull Long id,
                              boolean excluded) {
    }

    /** {@code name}: product name with brand, brand name, or category path such as "Men / Running". */
    public record TargetView(String type, long id, String name, boolean excluded) {
    }

    public record CouponInput(
            @NotBlank @Size(max = 40) String code,
            @NotBlank @Size(max = 200) String description,
            @NotNull @Pattern(regexp = TYPES) String type,
            @DecimalMin("0") @DecimalMax("10000") BigDecimal value,
            @Min(1) @Max(20) Integer buyQuantity,
            @Min(1) @Max(20) Integer getQuantity,
            Instant startsAt,
            Instant endsAt,
            @Min(1) @Max(1_000_000) Integer totalLimit,
            @Min(1) @Max(100) Integer perCustomerLimit,
            @DecimalMin("0") @DecimalMax("100000") BigDecimal minSpend,
            boolean firstOrderOnly,
            boolean membersOnly,
            boolean includeReleases,
            boolean stackable,
            boolean active,
            @NotNull @Size(max = 50) List<@Valid TargetInput> targets,
            Long version,
            @Pattern(regexp = LEVELS) String minLevel) {
    }

    public record PromotionInput(
            @NotBlank @Size(max = 80) String name,
            @Size(max = 200) String description,
            @NotNull @Pattern(regexp = TYPES) String type,
            @DecimalMin("0") @DecimalMax("10000") BigDecimal value,
            @Min(1) @Max(20) Integer buyQuantity,
            @Min(1) @Max(20) Integer getQuantity,
            Instant startsAt,
            Instant endsAt,
            @DecimalMin("0") @DecimalMax("100000") BigDecimal minSpend,
            boolean membersOnly,
            boolean includeReleases,
            boolean active,
            @NotNull @Size(max = 50) List<@Valid TargetInput> targets,
            Long version,
            @Pattern(regexp = LEVELS) String minLevel,
            @Pattern(regexp = LEVELS) String earlyLevel,
            Instant earlyStartsAt) {
    }

    /**
     * {@code status}: LIVE, SCHEDULED, ENDED, PAUSED or (coupons) USED_UP. {@code paidUses}: orders that were paid
     * with it. {@code discountGiven}: what those paid orders saved with it (promotions only; coupons: null).
     */
    public record OfferRow(long id, String code, String name, String type, BigDecimal value, Integer buyQuantity,
                           Integer getQuantity, Instant startsAt, Instant endsAt, String status, int timesUsed,
                           Integer totalLimit, long paidUses, BigDecimal discountGiven, boolean membersOnly,
                           boolean stackable, long version) {
    }

    public record OfferPage(List<OfferRow> items, int page, int pageSize, long total) {
    }

    /** Everything the editor needs. {@code deletable}: never used by a checkout or an order. */
    public record CouponView(long id, String code, String description, String type, BigDecimal value,
                             Integer buyQuantity, Integer getQuantity, Instant startsAt, Instant endsAt,
                             Integer totalLimit, Integer perCustomerLimit, BigDecimal minSpend, boolean firstOrderOnly,
                             boolean membersOnly, boolean includeReleases, boolean stackable, boolean active,
                             int timesUsed, long paidUses, String status, List<TargetView> targets, boolean deletable,
                             long version, String minLevel) {
    }

    public record PromotionView(long id, String name, String description, String type, BigDecimal value,
                                Integer buyQuantity, Integer getQuantity, Instant startsAt, Instant endsAt,
                                BigDecimal minSpend, boolean membersOnly, boolean includeReleases, boolean active,
                                long paidUses, BigDecimal discountGiven, String status, List<TargetView> targets,
                                boolean deletable, long version, String minLevel, String earlyLevel, Instant earlyStartsAt) {
    }

    /** A product, brand or category to pick as a target. */
    public record TargetOption(String type, long id, String name) {
    }

    public record Version(@NotNull Long version) {
    }
}
