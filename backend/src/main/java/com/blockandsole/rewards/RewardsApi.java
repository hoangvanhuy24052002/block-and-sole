package com.blockandsole.rewards;

import com.blockandsole.rewards.RewardsService.Activity;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Request and response bodies of Block & Sole Rewards. */
public final class RewardsApi {

    private RewardsApi() {
    }

    /**
     * One level. {@code spend}: dollars spent in 12 months to reach it. Benefits are cumulative: a level has
     * every benefit of the levels below it.
     */
    public record LevelView(String code, String name, BigDecimal spend, int pointsPerDollar, boolean freeStandard,
                            boolean freeExpress) {
    }

    /** The program as the storefront explains it. Points go in steps of {@code redeemPoints} worth {@code redeemValue}. */
    public record ProgramView(List<LevelView> levels, int redeemPoints, BigDecimal redeemValue, int redeemMaxPercent,
                              int signupBonus, int birthdayBonus, int reviewBonus, int reviewMonthlyLimit,
                              int expiryMonths, int earlyReleaseMinutes) {
    }

    /**
     * A customer's rewards. {@code value}: what the balance is worth in whole steps. {@code spend}: spend that
     * counts for the level (12 months). {@code nextLevel} and {@code spendToNext} are null at the top level.
     * {@code expiresAt}: when the points expire without earning or spending, null with none.
     * {@code birthdayOnFile}: a date of birth is saved (needed for the birthday bonus).
     */
    public record SummaryView(String level, int balance, BigDecimal value, BigDecimal spend, String nextLevel,
                              BigDecimal spendToNext, int pointsPerDollar, Instant expiresAt, boolean birthdayOnFile) {
    }

    /**
     * A row of points history. {@code kind}: EARN, EARN_REVERSAL, REDEEM, REDEEM_RETURN, SIGNUP, BIRTHDAY,
     * REVIEW, ADJUST or EXPIRE. {@code note} explains it; {@code orderNumber} links the order.
     */
    public record ActivityView(long id, String kind, int points, int balanceAfter, String note, String orderNumber,
                               Instant createdAt) {
        static ActivityView of(Activity a) {
            return new ActivityView(a.id(), a.kind(), a.points(), a.balanceAfter(), a.note(), a.orderNumber(), a.createdAt());
        }
    }

    public record HistoryPage(List<ActivityView> items, int page, int pageSize, long total) {
    }

    /** The customer's rewards page: summary and the first page of history. */
    public record RewardsView(SummaryView summary, HistoryPage history) {
    }

    /** Staff add (positive) or remove (negative) points; the reason is shown to the customer. */
    public record AdjustInput(@NotNull @Min(-RewardsService.MAX_ADJUSTMENT) @Max(RewardsService.MAX_ADJUSTMENT) Integer points,
                              @NotBlank @Size(max = 200) String reason) {
    }
}
