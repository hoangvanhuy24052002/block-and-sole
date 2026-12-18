package com.blockandsole.returns;

import java.util.Map;
import java.util.Set;

/**
 * Allowed changes of a return's status (spec section 11): its own record, never the order status.
 * Requested → approved or rejected; approved → received (or rejected when the items never came);
 * received → completed (refunded, or the exchange sent). Anything else is refused.
 */
public final class ReturnStatuses {

    private ReturnStatuses() {
    }

    static final Map<String, Set<String>> MOVES = Map.of(
            "REQUESTED", Set.of("APPROVED", "REJECTED"),
            "APPROVED", Set.of("RECEIVED", "REJECTED"),
            "RECEIVED", Set.of("COMPLETED"),
            "REJECTED", Set.of(),
            "COMPLETED", Set.of());

    /** Units in these returns are taken: they cannot be asked for again. */
    static final Set<String> OPEN_OR_DONE = Set.of("REQUESTED", "APPROVED", "RECEIVED", "COMPLETED");

    public static boolean mayMove(String from, String to) {
        return MOVES.getOrDefault(from, Set.of()).contains(to);
    }

    /** Reasons where the delivery charge goes back too (owner's choice, D74): the item was damaged, faulty or wrong. */
    static final Set<String> OUR_FAULT = Set.of("DAMAGED", "WRONG_ITEM");
}
