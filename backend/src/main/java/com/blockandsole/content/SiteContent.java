package com.blockandsole.content;

import java.time.Instant;
import java.util.List;

/** Public help content: the FAQ page, footer links and policy pages (cached; cleared after admin edits). */
public final class SiteContent {

    private SiteContent() {
    }

    /** Topics in a fixed order (ORDERS, SHIPPING, PAYMENT, RETURNS, SIZING, PRODUCTS, ACCOUNT); empty ones left out. */
    public record Faq(List<FaqTopic> topics) {
    }

    public record FaqTopic(String topic, List<FaqItem> items) {
    }

    /** {@code lang} on FAQ items, footer links and pages: "en" when a French page falls back to the English (D112). */
    public record FaqItem(long id, String question, String answer, String lang) {
    }

    /** Columns SHOP, HELP and ABOUT, each with its visible links; empty columns left out. */
    public record Footer(List<FooterColumn> columns) {
    }

    public record FooterColumn(String column, List<FooterLink> links) {
    }

    /** {@code href} is a store path such as "/sale" or an https address. */
    public record FooterLink(String label, String href, String lang) {
    }

    /** {@code legalReviewed} false: the page shows "DRAFT: needs legal review". */
    public record Page(String slug, String title, String body, boolean legalReviewed, Instant updatedAt, String lang) {
    }
}
