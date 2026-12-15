package com.blockandsole.order;

import java.util.Map;
import java.util.Set;

/**
 * Allowed changes of the order status and of the payment status (spec section 11). The return status
 * lives on its own record (Phase 11). Anything not listed here is refused.
 */
public final class OrderStatuses {

    private OrderStatuses() {
    }

    static final Map<String, Set<String>> ORDER = Map.ofEntries(
            Map.entry("AWAITING_PAYMENT", Set.of("CONFIRMED", "CANCELLED", "EXPIRED")),
            // A payment that arrives after expiry: confirmed if the stock can be held again, else cancelled and refunded.
            Map.entry("EXPIRED", Set.of("CONFIRMED", "CANCELLED")),
            Map.entry("CONFIRMED", Set.of("PROCESSING", "CANCELLED")),
            Map.entry("PROCESSING", Set.of("PACKED", "CANCELLED")),
            Map.entry("PACKED", Set.of("SHIPPED", "READY_FOR_PICKUP")),
            Map.entry("SHIPPED", Set.of("OUT_FOR_DELIVERY", "DELIVERED")),
            Map.entry("OUT_FOR_DELIVERY", Set.of("DELIVERED")),
            Map.entry("READY_FOR_PICKUP", Set.of("COLLECTED")),
            Map.entry("DELIVERED", Set.of()),
            Map.entry("COLLECTED", Set.of()),
            Map.entry("CANCELLED", Set.of()));

    static final Map<String, Set<String>> PAYMENT = Map.of(
            "PENDING", Set.of("PAID", "FAILED"),
            "FAILED", Set.of("PAID", "PENDING"),
            "PAID", Set.of("PARTIALLY_REFUNDED", "REFUNDED"),
            "PARTIALLY_REFUNDED", Set.of("REFUNDED"),
            "REFUNDED", Set.of());

    public static boolean orderMayMove(String from, String to) {
        return ORDER.getOrDefault(from, Set.of()).contains(to);
    }

    public static boolean paymentMayMove(String from, String to) {
        return PAYMENT.getOrDefault(from, Set.of()).contains(to);
    }
}
