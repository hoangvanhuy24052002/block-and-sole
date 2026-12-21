package com.blockandsole.campaign;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/** What marketing email takes in and gives out (spec section 18, D101–D107). Text is plain text only. */
public final class MarketingApi {

    private MarketingApi() {
    }

    static final String PLAIN = "^[^<>]*$";
    static final String PLAIN_MESSAGE = "Use plain text without < or >.";

    /** What people can subscribe to (D102). */
    public enum Topic {
        NEWS("News and offers", "Nouvelles et offres"), RELEASES("Release news", "Nouvelles des lancements"),
        PRICE_DROPS("Price drops on wishlist items", "Baisses de prix sur la liste de souhaits");

        private final String label;
        private final String labelFr;

        Topic(String label, String labelFr) {
            this.label = label;
            this.labelFr = labelFr;
        }

        public String label() {
            return label;
        }

        /** The topic's name in the reader's language (D110). */
        public String label(com.blockandsole.shared.i18n.Lang lang) {
            return lang.t(label, labelFr);
        }
    }

    /** Where consent was given or taken back (D101). */
    public enum Source { FOOTER, ACCOUNT, REGISTRATION, CHECKOUT, EMAIL_LINK, ADMIN }

    // --- public and account ----------------------------------------------------------------------

    public record SignUp(@NotBlank(message = "Enter your email.") @Email(message = "Enter a valid email address.")
                         @Size(max = 254) String email) {
    }

    public record TokenBody(@NotBlank @Size(max = 100) String token) {
    }

    /** What a confirmation link did. {@code topics}: the topics now confirmed. */
    public record Confirmed(List<Topic> topics) {
    }

    /** An unsubscribe key (a subscriber's or a campaign recipient's) and the topic to leave, or all. */
    public record UnsubscribeRequest(@NotBlank @Size(max = 60) String key, Topic topic, boolean all) {
    }

    /** What an unsubscribe link shows: the address, half hidden, and the topics it still gets. */
    public record UnsubscribeView(String email, List<Topic> topics, Topic campaignTopic) {
    }

    /** One topic on the account page. {@code waiting}: subscribed but not confirmed yet (footer sign-up). */
    public record TopicState(Topic topic, String label, boolean subscribed, boolean waiting) {
    }

    /** The account's marketing email choices. {@code emailVerified}: nothing is sent until it is (D101). */
    public record Preferences(String email, boolean emailVerified, List<TopicState> topics) {
    }

    public record PreferencesUpdate(@NotNull Set<Topic> topics) {
    }

    // --- admin ------------------------------------------------------------------------------------

    /** One content block (D104). Which fields apply depends on {@code type}. */
    public record Block(
            @NotNull @Pattern(regexp = "HEADING|TEXT|IMAGE|BUTTON|PRODUCTS", message = "Choose a block type.") String type,
            @Size(max = 2000, message = "Use at most 2,000 characters.") @Pattern(regexp = PLAIN, message = PLAIN_MESSAGE)
            String text,
            Long mediaId,
            @Size(max = 300) @Pattern(regexp = PLAIN, message = PLAIN_MESSAGE) String alt,
            @Size(max = 60) @Pattern(regexp = PLAIN, message = PLAIN_MESSAGE) String label,
            @Size(max = 500) String path,
            @Size(max = 4, message = "Pick at most 4 products.") List<Long> colourwayIds) {
    }

    /** Who receives a campaign (D103). Empty lists and nulls mean "no filter". */
    public record Audience(
            @Size(max = 13) List<@Pattern(regexp = "AB|BC|MB|NB|NL|NS|NT|NU|ON|PE|QC|SK|YT") String> provinces,
            @Size(max = 4) List<@Pattern(regexp = "STARTER|STREET|GOLD|ELITE") String> levels,
            @Min(value = 1, message = "Use 1 to 730 days.") @Max(value = 730, message = "Use 1 to 730 days.") Integer boughtWithinDays,
            boolean neverBought,
            @Size(max = 20) List<Long> brandIds) {

        public static Audience everyone() {
            return new Audience(List.of(), List.of(), null, false, List.of());
        }
    }

    public record CampaignInput(
            @NotBlank(message = "Name the campaign.") @Size(max = 120, message = "Use at most 120 characters.")
            @Pattern(regexp = PLAIN, message = PLAIN_MESSAGE) String name,
            @NotNull(message = "Choose a topic.") Topic topic,
            @NotBlank(message = "Write a subject line.") @Size(max = 150, message = "Use at most 150 characters.")
            @Pattern(regexp = PLAIN, message = PLAIN_MESSAGE) String subject,
            @Size(max = 150, message = "Use at most 150 characters.") @Pattern(regexp = PLAIN, message = PLAIN_MESSAGE)
            String preheader,
            @NotNull @Size(max = 30, message = "Use at most 30 blocks.") List<@Valid Block> blocks,
            @NotNull @Valid Audience audience,
            Long version) {
    }

    /** Send now ({@code at} empty) or at a time (D107). */
    public record ScheduleRequest(Instant at, @NotNull Long version) {
    }

    public record VersionBody(@NotNull Long version) {
    }

    public record AudienceCount(long people) {
    }

    public record CampaignRow(long id, String name, Topic topic, String subject, String status, Instant scheduledAt,
                              Instant startedAt, Instant finishedAt, long recipients, long sent, Instant updatedAt) {
    }

    public record CampaignPage(List<CampaignRow> items, java.util.Map<String, Long> counts) {
    }

    /** Results (D105). Order figures count paid orders within 7 days of a person's first click. */
    public record Results(long recipients, long queued, long sent, long failed, long skipped, long waiting,
                          long unsubscribed, long clickers, long clicks, long orders, BigDecimal sales) {
    }

    public record CampaignView(long id, String name, Topic topic, String subject, String preheader, List<Block> blocks,
                               Audience audience, String status, Instant scheduledAt, Instant startedAt,
                               Instant finishedAt, String createdBy, Instant createdAt, Instant updatedAt, long version,
                               Results results, List<LinkResult> links, boolean senderReady) {
    }

    public record LinkResult(String path, long clicks) {
    }

    public record Preview(String subject, String html, String text) {
    }

    /** A colour to pick for a products block. */
    public record ProductPick(long colourwayId, String productName, String brandName, String colourName, BigDecimal price,
                              String imageUrl, boolean live) {
    }

    public record SubscriberRow(long id, String email, boolean account, List<Topic> topics, List<Topic> waiting,
                                Instant createdAt) {
    }

    public record SubscriberPage(List<SubscriberRow> items, long total, java.util.Map<String, Long> topicCounts) {
    }

    public record ConsentEventView(String topic, String action, String source, String campaign, Instant at) {
    }

    public record SubscriberDetail(SubscriberRow subscriber, List<ConsentEventView> history) {
    }
}
