package com.blockandsole.settings;

import java.util.List;

/**
 * Public store details for the storefront shell (header, footer, page titles).
 * {@code announcement} is null when the announcement bar is switched off. {@code deliveryNote} is the
 * short delivery and returns line on product pages. {@code phone} and {@code address} are null when not set;
 * {@code social} lists only the networks with an address.
 */
public record SiteInfo(
        String storeName,
        String slogan,
        String announcement,
        String supportEmail,
        String country,
        String currency,
        String deliveryNote,
        String phone,
        String address,
        int returnWindowDays,
        List<SocialLink> social) {

    /** {@code network}: instagram, tiktok, youtube, facebook or x. */
    public record SocialLink(String network, String url) {
    }
}
