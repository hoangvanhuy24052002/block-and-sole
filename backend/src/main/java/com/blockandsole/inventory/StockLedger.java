package com.blockandsole.inventory;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Staff changes to units on hand at one location: locks the inventory row, refuses a result below zero or
 * below what is reserved for checkouts, and writes the append-only stock movement in the same transaction.
 */
@Component
public class StockLedger {

    /** What a change found and left. {@code onHandBefore} is 0 when the location had no row yet. */
    public record Result(int onHandBefore, int onHandAfter, int reserved) {
    }

    /** The change would leave fewer units than are reserved (or than zero). */
    public static final class BelowReservedException extends RuntimeException {
        private final int onHand;
        private final int reserved;

        BelowReservedException(int onHand, int reserved) {
            super("Stock cannot go below the reserved units");
            this.onHand = onHand;
            this.reserved = reserved;
        }

        public int onHand() {
            return onHand;
        }

        public int reserved() {
            return reserved;
        }

        /** Units that can leave: on hand minus reserved. */
        public int available() {
            return Math.max(0, onHand - reserved);
        }
    }

    public record Movement(String reason, String reference, Long userId, String adjustmentReason, String note) {
        public static Movement of(String reason, String reference, long userId) {
            return new Movement(reason, reference, userId, null, null);
        }
    }

    private final JdbcClient jdbc;
    private final Clock clock;

    StockLedger(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Current on hand and reserved, locked until the transaction ends; empty when the location has no row. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<int[]> lock(long variantId, long locationId) {
        return jdbc.sql("SELECT on_hand, reserved FROM inventory WHERE variant_id = :v AND location_id = :l FOR UPDATE")
                .param("v", variantId).param("l", locationId)
                .query((rs, n) -> new int[] {rs.getInt(1), rs.getInt(2)}).optional();
    }

    /** Adds {@code change} (may be negative) to units on hand. A change of 0 does nothing. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Result change(long variantId, long locationId, int change, Movement movement) {
        Optional<int[]> current = lock(variantId, locationId);
        int onHand = current.map(c -> c[0]).orElse(0);
        int reserved = current.map(c -> c[1]).orElse(0);
        int after = onHand + change;
        if (after < reserved || after < 0) {
            throw new BelowReservedException(onHand, reserved);
        }
        if (change == 0) {
            return new Result(onHand, onHand, reserved);
        }
        Timestamp now = Timestamp.from(clock.instant());
        if (current.isPresent()) {
            jdbc.sql("""
                            UPDATE inventory SET on_hand = :q, version = version + 1, updated_at = :now
                            WHERE variant_id = :v AND location_id = :l
                            """)
                    .param("q", after).param("now", now).param("v", variantId).param("l", locationId).update();
        } else {
            jdbc.sql("""
                            INSERT INTO inventory (variant_id, location_id, on_hand, created_at, updated_at)
                            VALUES (:v, :l, :q, :now, :now)
                            """)
                    .param("v", variantId).param("l", locationId).param("q", after).param("now", now).update();
        }
        jdbc.sql("""
                        INSERT INTO stock_movement (variant_id, location_id, on_hand_change, reason, reference, user_id,
                                                    adjustment_reason, note, created_at)
                        VALUES (:v, :l, :change, :reason, :ref, :user, :adjustment, :note, :now)
                        """)
                .param("v", variantId).param("l", locationId).param("change", change)
                .param("reason", movement.reason()).param("ref", movement.reference())
                .param("user", movement.userId(), java.sql.Types.BIGINT)
                .param("adjustment", movement.adjustmentReason()).param("note", movement.note())
                .param("now", now).update();
        return new Result(onHand, after, reserved);
    }
}
