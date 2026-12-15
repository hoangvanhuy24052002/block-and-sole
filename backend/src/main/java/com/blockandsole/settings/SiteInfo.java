package com.blockandsole.settings;

/**
 * Public store details for the storefront shell (header, footer, page titles).
 * {@code announcement} is null when the announcement bar is switched off. {@code deliveryNote} is the
 * short delivery and returns line on product pages.
 */
public record SiteInfo(
        String storeName,
        String slogan,
        String announcement,
        String supportEmail,
        String country,
        String currency,
        String deliveryNote) {
}
