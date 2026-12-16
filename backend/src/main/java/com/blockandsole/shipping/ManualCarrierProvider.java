package com.blockandsole.shipping;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Tracking links built from each carrier's public tracking page; no carrier API calls. */
@Component
class ManualCarrierProvider implements CarrierProvider {

    private static final Map<String, String> LINKS = Map.of(
            "CANADA_POST", "https://www.canadapost-postescanada.ca/track-reperage/en#/details/%s",
            "PUROLATOR", "https://www.purolator.com/en/shipping/tracker?pin=%s",
            "UPS", "https://www.ups.com/track?tracknum=%s",
            "FEDEX", "https://www.fedex.com/fedextrack/?trknbr=%s",
            "DHL", "https://www.dhl.com/ca-en/home/tracking.html?tracking-id=%s");

    private static final Map<String, String> NAMES = Map.of(
            "CANADA_POST", "Canada Post", "PUROLATOR", "Purolator", "UPS", "UPS", "FEDEX", "FedEx", "DHL", "DHL",
            "OTHER", "Carrier");

    @Override
    public String trackingUrl(String carrier, String trackingNumber) {
        String pattern = LINKS.get(carrier);
        return pattern == null ? null : pattern.formatted(URLEncoder.encode(trackingNumber, StandardCharsets.UTF_8));
    }

    @Override
    public String displayName(String carrier) {
        return NAMES.getOrDefault(carrier, "Carrier");
    }
}
