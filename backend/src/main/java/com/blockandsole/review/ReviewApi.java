package com.blockandsole.review;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Request and response bodies of reviews (spec section 13). Text is plain; the browser escapes it. */
public final class ReviewApi {

    private ReviewApi() {
    }

    /** What a customer writes. {@code fit}: SMALL, TRUE or LARGE (runs small, true to size, runs large). */
    public record ReviewInput(@NotNull @Min(1) @Max(5) Integer rating,
                              @NotBlank @Size(max = 100) String title,
                              @NotBlank @Size(min = 10, max = 5000) String body,
                              @Pattern(regexp = "SMALL|TRUE|LARGE") String fit,
                              @Size(max = 20) String size) {
    }

    public record PhotoView(long id, String url, String srcSet, int width, int height) {
    }

    /**
     * A published review. {@code verifiedPurchase} comes from a delivered or collected order, never from input.
     * {@code mine} and {@code votedHelpful} are for the person reading.
     */
    public record ReviewView(long id, int rating, String title, String body, String fit, String size, String author,
                             boolean verifiedPurchase, boolean demo, int helpfulCount, boolean votedHelpful,
                             boolean mine, Instant createdAt, boolean edited, List<PhotoView> photos,
                             boolean rewarded) {
    }

    public record StarCount(int stars, int count) {
    }

    /** Fit votes as counts of SMALL, TRUE and LARGE. */
    public record FitSummary(int small, int trueToSize, int large) {
    }

    public record Summary(BigDecimal average, int count, List<StarCount> distribution, FitSummary fit) {
    }

    /**
     * One page of a product's reviews with the summary over all of them. {@code myReview} is the reader's own
     * review of this product (even if hidden), so the page offers "Edit" instead of "Write".
     */
    public record ReviewPage(Summary summary, List<ReviewView> items, int page, int pageSize, long total,
                             MyReview myReview, boolean canWrite) {
    }

    /** The customer's own review, with its moderation state. */
    public record MyReview(long id, String productName, String productSlug, int rating, String title, String body,
                           String fit, String size, String status, String hiddenReason, Instant createdAt,
                           List<PhotoView> photos) {
    }

    public record ReportInput(@NotNull @Pattern(regexp = "SPAM|OFFENSIVE|OFF_TOPIC|PERSONAL_INFO|OTHER") String reason,
                              @Size(max = 500) String note) {
    }

    public record HideInput(@NotBlank @Size(max = 300) String reason) {
    }

    public record ReportView(String reason, String note, Instant createdAt, boolean resolved) {
    }

    /** A review as moderators see it, with its reports. */
    public record ModerationView(long id, String productName, String productSlug, int rating, String title, String body,
                                 String author, String status, String hiddenReason, int openReports,
                                 Instant createdAt, List<ReportView> reports) {
    }

    public record ModerationPage(List<ModerationView> items, int page, int pageSize, long total) {
    }
}
