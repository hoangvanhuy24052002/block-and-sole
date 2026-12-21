package com.blockandsole.content;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/** Requests and responses of the admin content screens: homepage sections, photos, FAQ, footer, policy pages. */
public final class ContentAdminApi {

    private ContentAdminApi() {
    }

    public static final String SECTION_TYPES = "HERO|EDITORIAL|BANNER|NEW_ARRIVALS|CATEGORIES|TRENDING|UPCOMING|BRANDS|SALE|REWARDS";
    public static final String FAQ_TOPICS = "ORDERS|SHIPPING|PAYMENT|RETURNS|SIZING|PRODUCTS|ACCOUNT";

    /** A campaign or editorial photo with its licence and credit. */
    public record MediaView(long id, String url, int width, int height, String alt, String source, String licence,
                            String credit, String creditUrl) {
    }

    /**
     * One homepage section. {@code status}: LIVE, SCHEDULED, ENDED or HIDDEN. Rails (product lists) have a title
     * ({@code headline}) and optional intro ({@code body}) only, and cannot be deleted, only hidden.
     */
    public record SectionView(long id, String key, String type, int position, boolean visible, Instant startsAt,
                              Instant endsAt, String status, String eyebrow, String headline, String verticalText,
                              String panelTitle, String body, String ctaLabel, String ctaHref, MediaView primary,
                              boolean deletable, long version, SectionFr fr) {
    }

    /**
     * The optional French of a section (D112). Empty fields show the English on French pages. Never null in views;
     * may be left out of input to keep nothing in French.
     */
    public record SectionFr(@Size(max = 80) String eyebrow, @Size(max = 120) String headline,
                            @Size(max = 80) String verticalText, @Size(max = 60) String panelTitle,
                            @Size(max = 400) String body, @Size(max = 40) String ctaLabel) {
    }

    public record SectionInput(
            @NotNull @Pattern(regexp = SECTION_TYPES) String type,
            boolean visible,
            Instant startsAt,
            Instant endsAt,
            @Size(max = 80) String eyebrow,
            @NotBlank @Size(max = 120) String headline,
            @Size(max = 80) String verticalText,
            @Size(max = 60) String panelTitle,
            @Size(max = 400) String body,
            @Size(max = 40) String ctaLabel,
            @Size(max = 300) String ctaHref,
            Long primaryAssetId,
            Long version,
            @jakarta.validation.Valid SectionFr fr) {
    }

    public record Order(@NotEmpty @Size(max = 100) List<@NotNull Long> ids) {
    }

    /** {@code questionFr} and {@code answerFr}: optional French (D112); empty shows the English. */
    public record FaqView(long id, String topic, String question, String answer, int position, boolean visible,
                          long version, String questionFr, String answerFr) {
    }

    public record FaqInput(@NotNull @Pattern(regexp = FAQ_TOPICS) String topic, @NotBlank @Size(max = 200) String question,
                           @NotBlank @Size(max = 4000) String answer, boolean visible, Long version,
                           @Size(max = 200) String questionFr, @Size(max = 4000) String answerFr) {
    }

    public record FooterLinkView(long id, String column, String label, String href, int position, boolean visible,
                                 long version, String labelFr) {
    }

    public record FooterLinkInput(@NotNull @Pattern(regexp = "SHOP|HELP|ABOUT") String column,
                                  @NotBlank @Size(max = 40) String label, @NotBlank @Size(max = 300) String href,
                                  boolean visible, Long version, @Size(max = 40) String labelFr) {
    }

    /** A policy page. {@code legalReviewed}: false shows "DRAFT: needs legal review" on the page. */
    public record PageView(String slug, String title, String body, boolean legalReviewed, Instant updatedAt,
                           long version, String titleFr, String bodyFr) {
    }

    /** The French title and body go together: a page shows its French only when both are filled in. */
    public record PageInput(@NotBlank @Size(max = 80) String title, @NotBlank @Size(max = 20000) String body,
                            boolean legalReviewed, @NotNull Long version, @Size(max = 80) String titleFr,
                            @Size(max = 20000) String bodyFr) {
    }

    public record Version(@NotNull Long version) {
    }
}
