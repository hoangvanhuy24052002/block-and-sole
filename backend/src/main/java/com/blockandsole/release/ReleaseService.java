package com.blockandsole.release;

import com.blockandsole.catalog.CatalogueCache;
import com.blockandsole.rewards.RewardsService;
import com.blockandsole.rewards.RewardsService.Level;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.i18n.Lang;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Releases (spec section 17, D81–D86). The server clock opens sales: the bag, checkout and order placing all
 * ask {@link #access} before a release colourway can be bought, and {@link #claim} counts purchase limits
 * under a lock on the release row in the transaction that places the order.
 */
@Service
public class ReleaseService {

    private static final Logger log = LoggerFactory.getLogger(ReleaseService.class);
    static final String EARLY_SETTING = "rewards.elite-early-release-minutes";
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE, MMM d 'at' h:mm a", Locale.CANADA);
    private static final DateTimeFormatter WHEN_FR =
            DateTimeFormatter.ofPattern("EEE d MMM 'à' H 'h' mm", Locale.forLanguageTag("fr-CA"));

    private final JdbcClient jdbc;
    private final Clock clock;
    private final RewardsService rewards;
    private final CatalogueCache catalogue;

    ReleaseService(JdbcClient jdbc, Clock clock, RewardsService rewards, CatalogueCache catalogue) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.rewards = rewards;
        this.catalogue = catalogue;
    }

    /** What customers see (D81). */
    public enum Status { UPCOMING, AVAILABLE, SOLD_OUT, DELAYED, CANCELLED }

    /** A release as stored, with the Elite window already resolved from the setting. */
    public record Release(long id, long colourwayId, Instant releaseAt, String state, int purchaseLimit,
                          boolean membersOnly, int earlyMinutes, String note, String method, Instant entryOpensAt,
                          Instant drawnAt, Instant drawClosedAt) {

        public Instant earlyOpensAt() {
            return releaseAt.minus(Duration.ofMinutes(earlyMinutes));
        }

        /** Sold by draw (D87): entries until the release time, then the draw; first-come only once it closes. */
        public boolean draw() {
            return "DRAW".equals(method);
        }

        /** A draw whose holds and waitlist are not settled yet: nothing sells first-come. */
        public boolean drawOpen() {
            return draw() && drawClosedAt == null;
        }
    }

    /** Who is buying: an account (with a confirmed email or not, Elite or not) or a guest. */
    public record Buyer(Long userId, boolean confirmed, boolean elite) {
        public static final Buyer GUEST = new Buyer(null, false, false);
    }

    /**
     * Whether this buyer may buy now. {@code reason}: null when open, else NOT_OPEN, DELAYED, CANCELLED or
     * MEMBERS_ONLY. {@code opensAt} is this buyer's opening time (earlier for Elite Collectors).
     */
    public record Access(boolean open, String reason, Instant opensAt, boolean early) {
    }

    // --- reading --------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public Map<Long, Release> forColourways(Collection<Long> colourwayIds) {
        if (colourwayIds.isEmpty()) {
            return Map.of();
        }
        int early = earlyMinutesSetting();
        Map<Long, Release> out = new HashMap<>();
        jdbc.sql(SELECT + " WHERE r.colourway_id IN (:ids)")
                .param("ids", colourwayIds)
                .query((rs, n) -> release(rs, early))
                .list()
                .forEach(r -> out.put(r.colourwayId(), r));
        return out;
    }

    static final String SELECT = """
            SELECT r.id, r.colourway_id, r.release_at, r.state, r.purchase_limit, r.members_only, r.early_minutes, r.note, r.method, r.entry_opens_at, r.drawn_at, r.draw_closed_at
            FROM product_release r""";

    static Release release(ResultSet rs, int earlySetting) throws SQLException {
        Object early = rs.getObject("early_minutes");
        String method = rs.getString("method");
        // Draws keep equal odds: no Elite early window (D84).
        int minutes = "DRAW".equals(method) ? 0 : early == null ? earlySetting : ((Number) early).intValue();
        return new Release(rs.getLong("id"), rs.getLong("colourway_id"), rs.getTimestamp("release_at").toInstant(),
                rs.getString("state"), rs.getInt("purchase_limit"), rs.getBoolean("members_only"), minutes,
                rs.getString("note"), method, instant(rs, "entry_opens_at"), instant(rs, "drawn_at"),
                instant(rs, "draw_closed_at"));
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    int earlyMinutesSetting() {
        return jdbc.sql("SELECT value FROM setting WHERE setting_key = :k").param("k", EARLY_SETTING)
                .query(String.class).optional().map(v -> {
                    try {
                        return Math.max(0, Integer.parseInt(v.trim()));
                    } catch (NumberFormatException e) {
                        return 0;
                    }
                }).orElse(0);
    }

    /** The buyer behind a session or bag. */
    @Transactional(readOnly = true)
    public Buyer buyer(Long userId) {
        if (userId == null) {
            return Buyer.GUEST;
        }
        boolean confirmed = jdbc.sql("SELECT email_verified_at IS NOT NULL FROM app_user WHERE id = :id")
                .param("id", userId).query(Boolean.class).optional().orElse(false);
        return new Buyer(userId, confirmed, rewards.member(userId).level() == Level.ELITE);
    }

    /** Whether the buyer may buy now (D81, D84, D86). */
    public Access access(Release r, Buyer b) {
        Instant now = clock.instant();
        boolean early = b.elite() && r.earlyMinutes() > 0;
        Instant opensAt = early ? r.earlyOpensAt() : r.releaseAt();
        if ("CANCELLED".equals(r.state())) {
            return new Access(false, "CANCELLED", opensAt, early);
        }
        if ("DELAYED".equals(r.state())) {
            return new Access(false, "DELAYED", opensAt, early);
        }
        if (r.drawOpen()) {
            // Sold by draw: only a winner's held pair can be bought until the draw closes (D88).
            return new Access(false, "DRAW", opensAt, false);
        }
        if (now.isBefore(opensAt)) {
            return new Access(false, "NOT_OPEN", opensAt, early);
        }
        if (r.membersOnly() && (b.userId() == null || !b.confirmed())) {
            return new Access(false, "MEMBERS_ONLY", opensAt, early);
        }
        return new Access(true, null, opensAt, early);
    }

    /** The status shown to everyone (no early window): stock decides between Available and Sold out. */
    public Status status(Release r, int available) {
        if ("CANCELLED".equals(r.state())) {
            return Status.CANCELLED;
        }
        if ("DELAYED".equals(r.state())) {
            return Status.DELAYED;
        }
        if (clock.instant().isBefore(r.releaseAt())) {
            return Status.UPCOMING;
        }
        if (r.drawOpen()) {
            return Status.SOLD_OUT; // every pair is in the draw until it closes
        }
        return available > 0 ? Status.AVAILABLE : Status.SOLD_OUT;
    }

    /** Pairs already bought of a release by an account, email or address (orders not cancelled or expired). */
    @Transactional(readOnly = true)
    public int bought(long releaseId, Long userId, String emailHash, String addressHash) {
        return bought(releaseId, userId, emailHash, addressHash, true);
    }

    /** {@code unpaid} false: for the bag, which may replace the customer's own unpaid order at checkout (D143). */
    private int bought(long releaseId, Long userId, String emailHash, String addressHash, boolean unpaid) {
        return jdbc.sql("""
                        SELECT COALESCE(SUM(rp.quantity), 0) FROM release_purchase rp
                        JOIN customer_order o ON o.id = rp.order_id AND o.status NOT IN ('CANCELLED', 'EXPIRED')
                        WHERE rp.release_id = :r AND (:unpaid OR o.status <> 'AWAITING_PAYMENT')
                          AND ((CAST(:user AS BIGINT) IS NOT NULL AND rp.user_id = :user)
                               OR (CAST(:email AS TEXT) IS NOT NULL AND rp.email_hash = :email)
                               OR (CAST(:address AS TEXT) IS NOT NULL AND rp.address_hash = :address))
                        """)
                .param("r", releaseId).param("unpaid", unpaid).param("user", userId, java.sql.Types.BIGINT)
                .param("email", emailHash, java.sql.Types.VARCHAR).param("address", addressHash, java.sql.Types.VARCHAR)
                .query(Integer.class).single();
    }

    /** The email of an account, hashed, for limits (null for guests). */
    String accountEmailHash(Long userId) {
        if (userId == null) {
            return null;
        }
        return jdbc.sql("SELECT email FROM app_user WHERE id = :id").param("id", userId).query(String.class)
                .optional().map(ReleaseService::emailHash).orElse(null);
    }

    // --- the bag ----------------------------------------------------------------------------------

    /**
     * Refuses adding to the bag before the release opens for this buyer, to someone who may not buy it, or
     * past the purchase limit. {@code quantity} is what the bag would hold of this colourway, all sizes. While a
     * draw runs, only the winner's held size, one pair, passes (D88).
     */
    @Transactional(readOnly = true)
    public void checkBag(long colourwayId, long variantId, Long userId, int quantity) {
        Release r = forColourways(List.of(colourwayId)).get(colourwayId);
        if (r == null) {
            return;
        }
        Buyer b = buyer(userId);
        Access a = access(r, b);
        if (!a.open() && !holdCovers(r, a, userId, Map.of(variantId, quantity))) {
            throw closed(r, a);
        }
        int already = bought(r.id(), userId, accountEmailHash(userId), null, false);
        if (already + quantity > r.purchaseLimit()) {
            throw limit(r, already);
        }
    }

    /** One bag line of a release colourway, for {@link #bagProblems}. */
    public record BagLine(long colourwayId, long variantId, int quantity) {
    }

    /**
     * Bag line states for release lines that cannot be bought now, by colourway: NOT_RELEASED, MEMBERS_ONLY,
     * OVER_LIMIT, DRAW_ONLY (a draw is running and this is not the customer's held pair) or UNAVAILABLE.
     */
    @Transactional(readOnly = true)
    public Map<Long, String> bagProblems(List<BagLine> lines, Long userId) {
        Map<Long, Map<Long, Integer>> byColourway = new HashMap<>();
        lines.forEach(l -> byColourway.computeIfAbsent(l.colourwayId(), k -> new HashMap<>())
                .merge(l.variantId(), l.quantity(), Integer::sum));
        Map<Long, Release> releases = forColourways(byColourway.keySet());
        if (releases.isEmpty()) {
            return Map.of();
        }
        Buyer b = buyer(userId);
        String emailHash = accountEmailHash(userId);
        Map<Long, String> out = new HashMap<>();
        for (Release r : releases.values()) {
            Map<Long, Integer> sizes = byColourway.get(r.colourwayId());
            int quantity = sizes.values().stream().mapToInt(Integer::intValue).sum();
            Access a = access(r, b);
            if (!a.open() && !holdCovers(r, a, userId, sizes)) {
                out.put(r.colourwayId(), "MEMBERS_ONLY".equals(a.reason()) ? "MEMBERS_ONLY"
                        : "CANCELLED".equals(a.reason()) ? "UNAVAILABLE"
                        : "DRAW".equals(a.reason()) ? "DRAW_ONLY" : "NOT_RELEASED");
            } else if (bought(r.id(), userId, emailHash, null, false) + quantity > r.purchaseLimit()) {
                out.put(r.colourwayId(), "OVER_LIMIT");
            }
        }
        return out;
    }

    /** While a draw runs: true when the lines are exactly the pair this customer holds (one pair, that size). */
    private boolean holdCovers(Release r, Access a, Long userId, Map<Long, Integer> quantityByVariant) {
        if (!"DRAW".equals(a.reason()) || userId == null) {
            return false;
        }
        Long held = heldVariant(r.id(), userId);
        int total = quantityByVariant.values().stream().mapToInt(Integer::intValue).sum();
        return held != null && total == 1 && quantityByVariant.getOrDefault(held, 0) == 1;
    }

    /** The size a customer holds in a draw (won or offered; the hold is active, also in their unpaid order), or null. */
    @Transactional(readOnly = true)
    public Long heldVariant(long releaseId, long userId) {
        return jdbc.sql("""
                        SELECT de.variant_id FROM draw_entry de
                        LEFT JOIN customer_order o ON o.id = de.order_id AND o.status = 'AWAITING_PAYMENT'
                        JOIN stock_reservation sr ON sr.reference IN ('DRAW-' || de.id, o.order_number)
                             AND sr.variant_id = de.variant_id AND sr.status = 'ACTIVE'
                        WHERE de.release_id = :r AND de.user_id = :u AND de.status IN ('WON', 'OFFERED') LIMIT 1
                        """)
                .param("r", releaseId).param("u", userId).query(Long.class).optional().orElse(null);
    }

    /**
     * SQL for the units of a size a customer holds in draws (added back to what they can buy, D88). {@code user}
     * and {@code variant} are SQL expressions.
     */
    public static String heldUnitsSql(String user, String variant) {
        return """
                (SELECT COUNT(*) FROM draw_entry de
                 JOIN stock_reservation sr ON sr.reference = 'DRAW-' || de.id AND sr.status = 'ACTIVE'
                 WHERE de.user_id = %s AND de.variant_id = %s AND de.status IN ('WON', 'OFFERED'))""".formatted(user, variant);
    }

    // --- placing an order -------------------------------------------------------------------------

    /** One order line, for {@link #claim}. */
    public record Bought(long variantId, int quantity) {
    }

    /**
     * Records what an order takes of each release and enforces the rules again under a lock on each release
     * row (in id order), so two checkouts at once cannot pass a limit (D83). Runs inside the order's
     * transaction: a refusal rolls the whole order back.
     *
     * @param addressKey the delivery street and postal code, or null for pickup
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void claim(long orderId, Long userId, String email, String addressKey, List<Bought> lines) {
        if (lines.isEmpty()) {
            return;
        }
        Map<Long, Integer> byRelease = new LinkedHashMap<>();
        Map<Long, Map<Long, Integer>> sizesByRelease = new HashMap<>();
        jdbc.sql("""
                        SELECT r.id AS release_id, v.id AS variant_id FROM product_variant v
                        JOIN product_release r ON r.colourway_id = v.colourway_id
                        WHERE v.id IN (:v)
                        """)
                .param("v", lines.stream().map(Bought::variantId).distinct().toList())
                .query((rs, n) -> Map.entry(rs.getLong("variant_id"), rs.getLong("release_id")))
                .list()
                .forEach(e -> lines.stream().filter(l -> l.variantId() == e.getKey()).forEach(l -> {
                    byRelease.merge(e.getValue(), l.quantity(), Integer::sum);
                    sizesByRelease.computeIfAbsent(e.getValue(), k -> new HashMap<>()).merge(l.variantId(), l.quantity(), Integer::sum);
                }));
        if (byRelease.isEmpty()) {
            return;
        }
        int early = earlyMinutesSetting();
        List<Release> locked = jdbc.sql(SELECT + " WHERE r.id IN (:ids) ORDER BY r.id FOR UPDATE")
                .param("ids", byRelease.keySet())
                .query((rs, n) -> release(rs, early))
                .list();
        Buyer b = buyer(userId);
        String emailHash = emailHash(email);
        String addressHash = addressKey == null ? null : sha256(addressKey);
        for (Release r : locked) {
            Access a = access(r, b);
            if (!a.open() && !holdCovers(r, a, userId, sizesByRelease.get(r.id()))) {
                throw closed(r, a);
            }
            int quantity = byRelease.get(r.id());
            int already = bought(r.id(), userId, emailHash, addressHash);
            if (already + quantity > r.purchaseLimit()) {
                throw limit(r, already);
            }
            jdbc.sql("""
                            INSERT INTO release_purchase (order_id, release_id, quantity, user_id, email_hash, address_hash)
                            VALUES (:o, :r, :q, :u, :e, :a)
                            """)
                    .param("o", orderId).param("r", r.id()).param("q", quantity).param("u", userId, java.sql.Types.BIGINT)
                    .param("e", emailHash).param("a", addressHash, java.sql.Types.VARCHAR).update();
        }
    }

    /** The street and postal code of a delivery address, normalised, as one key for limits. */
    public static String addressKey(String line1, String postalCode) {
        if (line1 == null || postalCode == null) {
            return null;
        }
        String street = line1.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", " ").trim();
        String postal = postalCode.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        return street + "|" + postal;
    }

    static String emailHash(String email) {
        return sha256(email.trim().toLowerCase(Locale.ROOT));
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // --- opening --------------------------------------------------------------------------------

    /**
     * Opens coming-soon products whose time has come: the product's own release date, or the first moment any
     * of its scheduled colourway releases opens for anyone (the Elite window included). Called by the release
     * job and before adding to the bag, so a release opens on the server clock to the second (D81).
     */
    @Transactional
    public int openDue() {
        Timestamp now = Timestamp.from(clock.instant());
        int early = earlyMinutesSetting();
        List<Long> opened = jdbc.sql("""
                        UPDATE product p SET status = 'ACTIVE', updated_at = now()
                        WHERE p.status = 'COMING_SOON'
                          AND ((p.release_at IS NOT NULL AND p.release_at <= :now)
                               OR EXISTS (SELECT 1 FROM product_release r JOIN colourway c ON c.id = r.colourway_id
                                          WHERE c.product_id = p.id AND r.state = 'SCHEDULED'
                                            AND r.release_at - make_interval(mins => CASE WHEN r.method = 'DRAW' THEN 0
                                                ELSE COALESCE(r.early_minutes, :early) END) <= :now))
                        RETURNING p.id
                        """)
                .param("now", now).param("early", early)
                .query(Long.class).list();
        if (!opened.isEmpty()) {
            log.info("Opened {} coming-soon product(s) for sale: {}", opened.size(), opened);
            afterCommit(catalogue::evictAll);
        }
        return opened.size();
    }

    static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    // --- errors -----------------------------------------------------------------------------------

    /**
     * The payment of an expired order arrived late: checks its releases again, under the same lock as
     * {@link #claim}. It was placed in time, so opening rules no longer matter; the purchase limit does (they may
     * have bought another pair since), and so does a cancelled release. The expired order does not count as bought.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void claimAgain(long orderId) {
        record Claimed(int quantity, Long userId, String emailHash, String addressHash) {
        }
        int early = earlyMinutesSetting();
        List<Release> locked = jdbc.sql(SELECT
                        + " WHERE r.id IN (SELECT release_id FROM release_purchase WHERE order_id = :o) ORDER BY r.id FOR UPDATE")
                .param("o", orderId).query((rs, n) -> release(rs, early)).list();
        for (Release r : locked) {
            if ("CANCELLED".equals(r.state())) {
                throw new ApiException(ErrorCode.RELEASE_CLOSED, "This release was cancelled.");
            }
            Claimed c = jdbc.sql("""
                            SELECT quantity, user_id, email_hash, address_hash FROM release_purchase
                            WHERE order_id = :o AND release_id = :r
                            """)
                    .param("o", orderId).param("r", r.id())
                    .query((rs, n) -> new Claimed(rs.getInt("quantity"), (Long) rs.getObject("user_id"),
                            rs.getString("email_hash"), rs.getString("address_hash")))
                    .single();
            int already = bought(r.id(), c.userId(), c.emailHash(), c.addressHash());
            if (already + c.quantity() > r.purchaseLimit()) {
                throw limit(r, already);
            }
        }
    }

    private ApiException closed(Release r, Access a) {
        String message = switch (a.reason()) {
            case "CANCELLED" -> "This release was cancelled.";
            case "DELAYED" -> "This release was delayed. A new date is coming soon.";
            case "MEMBERS_ONLY" -> "This release is for members: sign in with a confirmed email to buy it.";
            case "DRAW" -> "This release is sold by draw. Only winners can buy it until the draw closes.";
            default -> Lang.ofRequest().t("This release opens " + when(a.opensAt()) + ".",
                    "Ce lancement ouvre " + when(Lang.FR, a.opensAt()) + ".");
        };
        return new ApiException("MEMBERS_ONLY".equals(a.reason()) ? ErrorCode.MEMBERS_ONLY : ErrorCode.RELEASE_CLOSED,
                message);
    }

    private static ApiException limit(Release r, int already) {
        String pairs = r.purchaseLimit() == 1 ? "1 pair" : r.purchaseLimit() + " pairs";
        return new ApiException(ErrorCode.PURCHASE_LIMIT, already > 0
                ? "This release is limited to " + pairs + " per customer, and you already have " + already + "."
                : "This release is limited to " + pairs + " per customer.");
    }

    /** A time in the store's zone, for messages. */
    String when(Instant at) {
        ZoneId zone = storeZone();
        return WHEN.format(at.atZone(zone)).replace("AM", "a.m.").replace("PM", "p.m.") + " " + shortZone(zone, at);
    }

    /** {@link #when(Instant)} in the reader's language: "le jeu. 4 mars à 10 h 00 HNE" in French (D110). */
    String when(Lang lang, Instant at) {
        if (!lang.fr()) {
            return when(at);
        }
        ZoneId zone = storeZone();
        return "le " + WHEN_FR.format(at.atZone(zone)) + " "
                + DateTimeFormatter.ofPattern("zzz", lang.locale()).format(at.atZone(zone));
    }

    private static String shortZone(ZoneId zone, Instant at) {
        return DateTimeFormatter.ofPattern("zzz", Locale.CANADA).format(at.atZone(zone));
    }

    ZoneId storeZone() {
        return jdbc.sql("SELECT value FROM setting WHERE setting_key = 'store.time-zone'").query(String.class)
                .optional().map(ZoneId::of).orElse(ZoneId.of("America/Toronto"));
    }
}
