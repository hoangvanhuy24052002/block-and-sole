package com.blockandsole.shipping;

/**
 * Turns a carrier and tracking number into a tracking link (spec section 11). Tracking is entered by
 * hand for now; a carrier API implementation can replace this later without changing callers.
 */
public interface CarrierProvider {

    /** The public tracking page, or {@code null} when the carrier has no known link. */
    String trackingUrl(String carrier, String trackingNumber);

    /** The carrier's name as customers know it. */
    String displayName(String carrier);
}
