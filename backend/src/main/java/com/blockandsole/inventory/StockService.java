package com.blockandsole.inventory;

import com.blockandsole.catalog.CatalogueCache;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stock levels per variant and location (spec section 10). Available = on_hand - reserved.
 * <ul>
 *   <li>Every change is one conditional UPDATE on the {@code inventory} row, so two checkouts racing
 *       for the last pair cannot both succeed: the second UPDATE finds nothing left and matches no row.
 *       The table's CHECK constraints are the last line of defence.</li>
 *   <li>Every change writes an append-only {@code stock_movement} in the same transaction.</li>
 *   <li>Adding to the bag never reserves. Checkout (Phase 5) reserves for {@link #RESERVATION_TTL};
 *       {@link #expireDue()} gives back what was never paid for.</li>
 * </ul>
 */
@Service
public class StockService {

    public static final Duration RESERVATION_TTL = Duration.ofMinutes(15);
    private static final Logger log = LoggerFactory.getLogger(StockService.class);

    private final JdbcClient jdbc;
    private final Clock clock;
    private final CatalogueCache cache;
    private final Counter expired;

    StockService(JdbcClient jdbc, Clock clock, CatalogueCache cache, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.cache = cache;
        this.expired = Counter.builder("stock.reservations.expired")
                .description("Units whose checkout reservation ran out unpaid")
                .register(meters);
    }

    /** One held line: what was reserved, where. */
    public record Reservation(long id, long variantId, long locationId, int quantity, Instant expiresAt) {
    }

    /** Units of a variant customers can buy online now (warehouses that ship online). */
    @Transactional(readOnly = true)
    public int availableOnline(long variantId) {
        return jdbc.sql("SELECT COALESCE(MAX(available), 0) FROM variant_online_availability WHERE variant_id = :v")
                .param("v", variantId).query(Integer.class).single();
    }

    /**
     * Holds {@code quantity} units of a variant for a checkout, from one location that ships online
     * (the one with the most available first). Throws {@link ErrorCode#OUT_OF_STOCK} when no single
     * location can cover it. Joins the caller's transaction, so a checkout reserving several lines
     * holds all of them or none. Several sizes in one transaction: reserve them in variant order, the order
     * every other stock change uses, or two shoppers can block each other.
     */
    @Transactional
    public Reservation reserve(long variantId, int quantity, String reference) {
        return reserve(variantId, quantity, reference, RESERVATION_TTL);
    }

    /** As {@link #reserve(long, int, String)}, held for {@code ttl} (draw winners: 24 hours and a margin, D88). */
    @Transactional
    public Reservation reserve(long variantId, int quantity, String reference, Duration ttl) {
        if (quantity < 1) {
            throw new IllegalArgumentException("quantity must be positive");
        }
        List<Long> candidates = jdbc.sql("""
                        SELECT i.location_id FROM inventory i
                        JOIN location l ON l.id = i.location_id AND l.active AND l.ships_online
                        WHERE i.variant_id = :v AND i.on_hand - i.reserved >= :q
                        ORDER BY i.on_hand - i.reserved DESC, i.location_id
                        """)
                .param("v", variantId).param("q", quantity)
                .query(Long.class).list();
        for (long locationId : candidates) {
            // The check and the change are one statement: another transaction that took the units first
            // makes this match no row (PostgreSQL re-checks the WHERE after waiting for its row lock).
            Integer left = jdbc.sql("""
                            UPDATE inventory SET reserved = reserved + :q, version = version + 1, updated_at = now()
                            WHERE variant_id = :v AND location_id = :l AND on_hand - reserved >= :q
                            RETURNING on_hand - reserved
                            """)
                    .param("q", quantity).param("v", variantId).param("l", locationId)
                    .query(Integer.class).optional().orElse(null);
            if (left == null) {
                continue;
            }
            Instant expiresAt = clock.instant().plus(ttl);
            long id = jdbc.sql("""
                            INSERT INTO stock_reservation (variant_id, location_id, quantity, reference, expires_at)
                            VALUES (:v, :l, :q, :ref, :exp) RETURNING id
                            """)
                    .param("v", variantId).param("l", locationId).param("q", quantity).param("ref", reference)
                    .param("exp", Timestamp.from(expiresAt))
                    .query(Long.class).single();
            movement(variantId, locationId, 0, quantity, "RESERVED", reservationRef(id), null);
            if (left == 0) {
                cache.evictAll(); // the size may have just sold out online
            }
            return new Reservation(id, variantId, locationId, quantity, expiresAt);
        }
        throw new ApiException(ErrorCode.OUT_OF_STOCK, "There is not enough stock left for this size.");
    }

    /**
     * Moves a held pair from one reference to another (a draw hold to the order that pays for it), with a new
     * expiry. Returns the units moved; 0 when nothing active is held under {@code from}.
     */
    @Transactional
    public int transfer(String from, String to, Instant expiresAt) {
        return jdbc.sql("""
                        UPDATE stock_reservation SET reference = :to, expires_at = :exp, updated_at = now()
                        WHERE reference = :from AND status = 'ACTIVE' RETURNING quantity
                        """)
                .param("to", to).param("exp", Timestamp.from(expiresAt)).param("from", from)
                .query(Integer.class).list().stream().mapToInt(Integer::intValue).sum();
    }

    /**
     * Units still held (ACTIVE) for a checkout reference. Locks those holds until the caller's transaction ends:
     * {@link #expireDue} skips locked rows, so what was counted here is still there to {@link #consume}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int lockActiveUnits(String reference) {
        return jdbc.sql("SELECT quantity FROM stock_reservation WHERE reference = :r AND status = 'ACTIVE' ORDER BY id FOR UPDATE")
                .param("r", reference).query(Integer.class).list().stream().mapToInt(Integer::intValue).sum();
    }

    /** Gives back every active reservation of a checkout (cancelled or failed payment). Returns units released. */
    @Transactional
    public int release(String reference) {
        return finish(reference, "RELEASED", "RELEASED", false);
    }

    /** Turns a paid checkout's reservations into a sale: the units leave on_hand. Returns units sold. */
    @Transactional
    public int consume(String reference) {
        return finish(reference, "CONSUMED", "SOLD", true);
    }

    /**
     * A sold order was cancelled before it shipped: its units go back on hand where they were sold from.
     * Callers make sure this runs once per order (the order row is locked and moves to CANCELLED). Returns units.
     */
    @Transactional
    public int restockSold(String reference) {
        int units = 0;
        boolean backInStock = false;
        for (SoldAt s : soldNotRestocked(reference, null)) {
            backInStock |= putBack(s.variantId(), s.locationId(), s.units(), reference);
            units += s.units();
        }
        if (backInStock) {
            cache.evictAll();
        }
        return units;
    }

    /**
     * Some units of one sold size were cancelled before they shipped (single-item cancellation): they go back
     * on hand where they were sold from. Units already put back for this reference are never put back twice,
     * so a later whole-order cancel only restocks the rest. Returns units put back.
     */
    @Transactional
    public int restockSoldUnits(String reference, long variantId, int units) {
        int left = units;
        boolean backInStock = false;
        for (SoldAt s : soldNotRestocked(reference, variantId)) {
            if (left == 0) {
                break;
            }
            int q = Math.min(left, s.units());
            backInStock |= putBack(s.variantId(), s.locationId(), q, reference);
            left -= q;
        }
        if (backInStock) {
            cache.evictAll();
        }
        return units - left;
    }

    /** Units of a reference sold from each place, minus those already put back (movements CANCELLED). */
    private record SoldAt(long variantId, long locationId, int units) {
    }

    private List<SoldAt> soldNotRestocked(String reference, Long variantId) {
        return jdbc.sql("""
                        SELECT r.variant_id, r.location_id, sum(r.quantity) - COALESCE((SELECT sum(m.on_hand_change)
                               FROM stock_movement m WHERE m.reference = :ref AND m.reason = 'CANCELLED'
                               AND m.variant_id = r.variant_id AND m.location_id = r.location_id), 0) AS units
                        FROM stock_reservation r
                        WHERE r.reference = :ref AND r.status = 'CONSUMED' AND (:v::BIGINT IS NULL OR r.variant_id = :v)
                        GROUP BY r.variant_id, r.location_id ORDER BY r.variant_id, r.location_id
                        """)
                .param("ref", reference).param("v", variantId, java.sql.Types.BIGINT)
                .query((rs, n) -> new SoldAt(rs.getLong("variant_id"), rs.getLong("location_id"), rs.getInt("units")))
                .list().stream().filter(s -> s.units() > 0).toList();
    }

    /** Adds units back on hand; true when the size was sold out there before. */
    private boolean putBack(long variantId, long locationId, int units, String reference) {
        int before = jdbc.sql("""
                        UPDATE inventory SET on_hand = on_hand + :q, version = version + 1, updated_at = now()
                        WHERE variant_id = :v AND location_id = :l RETURNING on_hand - reserved - :q
                        """)
                .param("q", units).param("v", variantId).param("l", locationId)
                .query(Integer.class).single();
        movement(variantId, locationId, units, 0, "CANCELLED", reference, null);
        return before <= 0;
    }

    /**
     * Holds and sells units at once, for a free exchange replacement (Phase 11): the units leave what customers
     * can buy now, exactly as a paid order's do. Throws {@link ErrorCode#OUT_OF_STOCK} when the size is gone.
     */
    @Transactional
    public void sellNow(long variantId, int quantity, String reference) {
        reserve(variantId, quantity, reference);
        consume(reference);
    }

    /**
     * Releases reservations past their expiry. Rows are claimed with SKIP LOCKED, so several app
     * instances can run this at once without double-releasing. Returns units released.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int expireDue() {
        List<Reservation> due = jdbc.sql("""
                        UPDATE stock_reservation SET status = 'EXPIRED', updated_at = now()
                        WHERE id IN (SELECT id FROM stock_reservation WHERE status = 'ACTIVE' AND expires_at <= :now
                                     ORDER BY expires_at LIMIT 500 FOR UPDATE SKIP LOCKED)
                        RETURNING id, variant_id, location_id, quantity, expires_at
                        """)
                .param("now", Timestamp.from(clock.instant()))
                .query((rs, n) -> new Reservation(rs.getLong("id"), rs.getLong("variant_id"), rs.getLong("location_id"),
                        rs.getInt("quantity"), rs.getTimestamp("expires_at").toInstant()))
                .list();
        int units = giveBack(due, "EXPIRED", false);
        if (units > 0) {
            expired.increment(units);
            log.info("Released {} expired reservation(s), {} unit(s)", due.size(), units);
        }
        return units;
    }

    private int finish(String reference, String status, String reason, boolean sold) {
        List<Reservation> held = jdbc.sql("""
                        UPDATE stock_reservation SET status = :status, updated_at = now()
                        WHERE reference = :ref AND status = 'ACTIVE'
                        RETURNING id, variant_id, location_id, quantity, expires_at
                        """)
                .param("status", status).param("ref", reference)
                .query((rs, n) -> new Reservation(rs.getLong("id"), rs.getLong("variant_id"), rs.getLong("location_id"),
                        rs.getInt("quantity"), rs.getTimestamp("expires_at").toInstant()))
                .list();
        return giveBack(held, reason, sold);
    }

    private int giveBack(List<Reservation> reservations, String reason, boolean sold) {
        int units = 0;
        boolean backInStock = false;
        List<Reservation> ordered = new ArrayList<>(reservations);
        // Same lock order everywhere (variant, location) so concurrent releases cannot deadlock.
        ordered.sort((a, b) -> a.variantId() != b.variantId()
                ? Long.compare(a.variantId(), b.variantId()) : Long.compare(a.locationId(), b.locationId()));
        for (Reservation r : ordered) {
            int before = jdbc.sql("""
                            UPDATE inventory SET reserved = reserved - :q, on_hand = on_hand - :sold,
                                version = version + 1, updated_at = now()
                            WHERE variant_id = :v AND location_id = :l
                            RETURNING on_hand - reserved - :freed
                            """)
                    .param("q", r.quantity()).param("sold", sold ? r.quantity() : 0)
                    .param("freed", sold ? 0 : r.quantity())
                    .param("v", r.variantId()).param("l", r.locationId())
                    .query(Integer.class).single();
            backInStock |= !sold && before == 0;
            movement(r.variantId(), r.locationId(), sold ? -r.quantity() : 0, -r.quantity(), reason,
                    reservationRef(r.id()), null);
            units += r.quantity();
        }
        if (backInStock) {
            cache.evictAll(); // a sold-out size is available again
        }
        return units;
    }

    private void movement(long variantId, long locationId, int onHandChange, int reservedChange, String reason,
                          String reference, Long userId) {
        jdbc.sql("""
                        INSERT INTO stock_movement (variant_id, location_id, on_hand_change, reserved_change, reason, reference, user_id)
                        VALUES (:v, :l, :oh, :rc, :reason, :ref, :user)
                        """)
                .param("v", variantId).param("l", locationId).param("oh", onHandChange).param("rc", reservedChange)
                .param("reason", reason).param("ref", reference).param("user", userId, java.sql.Types.BIGINT)
                .update();
    }

    private static String reservationRef(long id) {
        return "reservation:" + id;
    }
}
