package com.blockandsole.pricing;

import com.blockandsole.pricing.PriceCalculator.CouponRule;
import com.blockandsole.pricing.PriceCalculator.Target;
import com.blockandsole.rewards.RewardsService;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Coupons (spec section 12): looking a code up, checking who may use it, and counting uses.
 * <ul>
 *   <li>One coupon per order. The bag carries at most one.</li>
 *   <li>A use is claimed when payment starts ({@link #claim}), redeemed when paid, released when the
 *       checkout fails or expires, which gives the use back.</li>
 *   <li>The total limit holds under simultaneous checkouts: claiming is one conditional update, and the
 *       row lock it takes also serialises the per-customer count.</li>
 * </ul>
 */
@Service
public class CouponService {

    private static final Logger log = LoggerFactory.getLogger(CouponService.class);

    private final JdbcClient jdbc;
    private final Clock clock;

    private final RewardsService rewards;

    CouponService(JdbcClient jdbc, Clock clock, RewardsService rewards) {
        this.rewards = rewards;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Who is using a coupon. In the bag a guest has no email yet; checkout always has one. */
    public record CouponCustomer(Long userId, String email) {
        public static CouponCustomer guest() {
            return new CouponCustomer(null, null);
        }
    }

    /** A coupon and, when it cannot be used now, why: INACTIVE, NOT_STARTED, EXPIRED, USED_UP, SIGN_IN_REQUIRED, LEVEL_REQUIRED, NOT_FIRST_ORDER, LIMIT_REACHED. */
    public record CouponCheck(CouponRule rule, String problem) {
    }

    private record Row(long id, String code, String description, String type, BigDecimal value, Integer buy,
                       Integer get, Instant startsAt, Instant endsAt, Integer totalLimit, Integer perCustomerLimit,
                       BigDecimal minSpend, boolean firstOrderOnly, boolean membersOnly, boolean includeReleases,
                       boolean active, int timesUsed, boolean stackable, String minLevel) {
    }

    /** The id of an existing coupon with this code, whatever its state. Codes ignore case and spaces. */
    @Transactional(readOnly = true)
    public Optional<Long> idForCode(String code) {
        String normalised = normalise(code);
        if (normalised.isEmpty()) {
            return Optional.empty();
        }
        return jdbc.sql("SELECT id FROM coupon WHERE code = :c").param("c", normalised).query(Long.class).optional();
    }

    /**
     * Takes one use for a checkout. Must run inside the checkout's transaction: if anything later fails,
     * the use is given back by the rollback. Refuses with {@code COUPON_REJECTED} when the coupon cannot
     * be used, including when the last use was just taken by someone else.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void claim(long couponId, CouponCustomer customer, String reference) {
        if (customer.email() == null || customer.email().isBlank()) {
            throw new IllegalArgumentException("Claiming a coupon needs the customer's email");
        }
        Timestamp now = Timestamp.from(clock.instant());
        int updated = jdbc.sql("""
                        UPDATE coupon SET times_used = times_used + 1, updated_at = now()
                        WHERE id = :id AND active AND (starts_at IS NULL OR starts_at <= :now)
                          AND (ends_at IS NULL OR ends_at > :now) AND (total_limit IS NULL OR times_used < total_limit)
                        """)
                .param("id", couponId).param("now", now).update();
        Row row = row(couponId).orElseThrow(() -> ApiException.notFound("Coupon"));
        if (updated == 0) {
            String problem = problem(row, customer);
            throw rejected(problem != null ? problem : "USED_UP");
        }
        // Still holding the coupon's row lock, so a second checkout by the same customer waits here.
        String problem = problem(row, customer);
        if (problem != null) {
            throw rejected(problem);
        }
        jdbc.sql("""
                        INSERT INTO coupon_redemption (coupon_id, user_id, email_hash, reference)
                        VALUES (:coupon, :user, :hash, :ref)
                        """)
                .param("coupon", couponId).param("user", customer.userId()).param("hash", emailHash(customer.email()))
                .param("ref", reference).update();
        log.info("Coupon {} claimed for checkout {}", couponId, reference);
    }

    /**
     * Takes a released use again: the payment of an expired checkout arrived late. They ordered in time, so the
     * code's dates and on/off switch no longer matter, but its limits do: {@code COUPON_REJECTED} when someone
     * else took the last use or this customer used it on another order. Does nothing without a released use.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void claimAgain(String reference) {
        record Use(long id, long couponId, Long userId, String emailHash) {
        }
        record Limits(int perCustomer, boolean firstOrderOnly) {
        }
        Optional<Use> released = jdbc.sql("""
                        SELECT id, coupon_id, user_id, email_hash FROM coupon_redemption
                        WHERE reference = :r AND status = 'RELEASED' FOR UPDATE
                        """)
                .param("r", reference)
                .query((rs, n) -> new Use(rs.getLong("id"), rs.getLong("coupon_id"), (Long) rs.getObject("user_id"),
                        rs.getString("email_hash")))
                .optional();
        if (released.isEmpty()) {
            return;
        }
        Use use = released.get();
        // Locks the coupon's row, so another checkout by the same customer waits here.
        Limits limits = jdbc.sql("""
                        UPDATE coupon SET times_used = times_used + 1, updated_at = now()
                        WHERE id = :id AND (total_limit IS NULL OR times_used < total_limit)
                        RETURNING CASE WHEN first_order_only THEN 1 ELSE COALESCE(per_customer_limit, 0) END, first_order_only
                        """)
                .param("id", use.couponId()).query((rs, n) -> new Limits(rs.getInt(1), rs.getBoolean(2))).optional()
                .orElseThrow(() -> rejected("USED_UP"));
        if (limits.perCustomer() > 0 && usesBy(use.couponId(), use.emailHash(), use.userId()) >= limits.perCustomer()) {
            throw rejected("LIMIT_REACHED");
        }
        if (limits.firstOrderOnly()) {
            String email = jdbc.sql("SELECT email FROM customer_order WHERE order_number = :r").param("r", reference)
                    .query(String.class).optional().orElse(null);
            if (hasOrdered(use.userId(), email)) {
                throw rejected("NOT_FIRST_ORDER");
            }
        }
        jdbc.sql("UPDATE coupon_redemption SET status = 'CLAIMED', updated_at = now() WHERE id = :id")
                .param("id", use.id()).update();
        log.info("Coupon {} claimed again for checkout {}", use.couponId(), reference);
    }

    private int usesBy(long couponId, String emailHash, Long userId) {
        return jdbc.sql("""
                        SELECT count(*) FROM coupon_redemption
                        WHERE coupon_id = :id AND status <> 'RELEASED' AND (email_hash = :hash OR user_id = :user)
                        """)
                .param("id", couponId).param("hash", emailHash).param("user", userId == null ? -1L : userId)
                .query(Integer.class).single();
    }

    /**
     * An earlier paid order by this account or to this email, also as a guest. Orders cancelled before they shipped
     * don't count, and nor does the order being placed, which is not paid yet.
     */
    private boolean hasOrdered(Long userId, String email) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM customer_order
                        WHERE paid_at IS NOT NULL AND status NOT IN ('AWAITING_PAYMENT', 'EXPIRED', 'CANCELLED')
                          AND (user_id = :user OR lower(email) = :email
                               OR lower(email) = (SELECT lower(u.email) FROM app_user u WHERE u.id = :user)))
                        """)
                .param("user", userId == null ? -1L : userId)
                .param("email", email == null ? "" : email.trim().toLowerCase(Locale.ROOT))
                .query(Boolean.class).single();
    }

    /** The checkout was paid: the use is final. */
    @Transactional
    public void redeem(String reference) {
        jdbc.sql("UPDATE coupon_redemption SET status = 'REDEEMED', updated_at = now() WHERE reference = :r AND status = 'CLAIMED'")
                .param("r", reference).update();
    }

    /** The checkout failed or expired unpaid: gives the use back (spec section 12). Safe to call twice. */
    @Transactional
    public void release(String reference) {
        Optional<Long> couponId = jdbc.sql("""
                        UPDATE coupon_redemption SET status = 'RELEASED', updated_at = now()
                        WHERE reference = :r AND status = 'CLAIMED' RETURNING coupon_id
                        """)
                .param("r", reference).query(Long.class).optional();
        couponId.ifPresent(id -> {
            jdbc.sql("UPDATE coupon SET times_used = times_used - 1, updated_at = now() WHERE id = :id AND times_used > 0")
                    .param("id", id).update();
            log.info("Coupon {} use released for checkout {}", id, reference);
        });
    }

    // --- helpers -------------------------------------------------------------------------------

    private String problem(Row row, CouponCustomer customer) {
        Instant now = clock.instant();
        if (!row.active()) {
            return "INACTIVE";
        }
        if (row.startsAt() != null && now.isBefore(row.startsAt())) {
            return "NOT_STARTED";
        }
        if (row.endsAt() != null && !now.isBefore(row.endsAt())) {
            return "EXPIRED";
        }
        if (row.totalLimit() != null && row.timesUsed() > row.totalLimit()) {
            return "USED_UP";
        }
        if ((row.membersOnly() || row.firstOrderOnly() || row.minLevel() != null) && customer.userId() == null) {
            return "SIGN_IN_REQUIRED";
        }
        if (row.minLevel() != null && rewards.member(customer.userId()).rank() < RewardsService.Level.valueOf(row.minLevel()).ordinal()) {
            return "LEVEL_REQUIRED";
        }
        if (row.firstOrderOnly() && hasOrdered(customer.userId(), customer.email())) {
            return "NOT_FIRST_ORDER";
        }
        // Someone has only one first order, whatever limit the code has.
        Integer limit = row.firstOrderOnly() ? Integer.valueOf(1) : row.perCustomerLimit();
        if (limit != null && (customer.userId() != null || customer.email() != null)) {
            int used = usesBy(row.id(), customer.email() == null ? "" : emailHash(customer.email()), customer.userId());
            if (used >= limit) {
                return "LIMIT_REACHED";
            }
        }
        return null;
    }

    /** In the bag, a coupon whose uses are all taken is refused; at checkout {@link #claim} decides. */
    private static boolean usedUp(Row row) {
        return row.totalLimit() != null && row.timesUsed() >= row.totalLimit();
    }

    @Transactional(readOnly = true)
    public CouponCheck check(long couponId, CouponCustomer customer) {
        Row row = row(couponId).orElseThrow(() -> ApiException.notFound("Coupon"));
        String problem = problem(row, customer);
        if (problem == null && usedUp(row)) {
            problem = "USED_UP";
        }
        return new CouponCheck(rule(row), problem);
    }

    private Optional<Row> row(long id) {
        return jdbc.sql("""
                        SELECT id, code, description, type, value, buy_quantity, get_quantity, starts_at, ends_at,
                               total_limit, per_customer_limit, min_spend, first_order_only, members_only,
                               include_releases, active, times_used, stackable, min_level
                        FROM coupon WHERE id = :id""")
                .param("id", id)
                .query((rs, n) -> new Row(rs.getLong("id"), rs.getString("code"), rs.getString("description"),
                        rs.getString("type"), rs.getBigDecimal("value"), (Integer) rs.getObject("buy_quantity"),
                        (Integer) rs.getObject("get_quantity"), instant(rs.getTimestamp("starts_at")),
                        instant(rs.getTimestamp("ends_at")), (Integer) rs.getObject("total_limit"),
                        (Integer) rs.getObject("per_customer_limit"), rs.getBigDecimal("min_spend"),
                        rs.getBoolean("first_order_only"), rs.getBoolean("members_only"),
                        rs.getBoolean("include_releases"), rs.getBoolean("active"), rs.getInt("times_used"),
                        rs.getBoolean("stackable"), rs.getString("min_level")))
                .optional();
    }

    private CouponRule rule(Row row) {
        List<Target> targets = jdbc.sql("SELECT target_type, target_id, excluded FROM coupon_target WHERE coupon_id = :id")
                .param("id", row.id())
                .query((rs, n) -> new Target(rs.getString("target_type"), rs.getLong("target_id"), rs.getBoolean("excluded")))
                .list();
        return new CouponRule(row.id(), row.code(), row.description(), row.type(), row.value(), row.buy(), row.get(),
                row.minSpend(), row.includeReleases(), targets, row.stackable());
    }

    public static ApiException rejected(String problem) {
        return rejected(problem, null);
    }

    /** {@code amount}: money still to spend (MIN_SPEND) or items still to add (NEEDS_MORE_ITEMS). */
    public static ApiException rejected(String problem, BigDecimal amount) {
        String text = switch (problem) {
            case "MIN_SPEND" -> amount == null ? message(problem) : "Spend $" + amount + " more to use this code.";
            case "NEEDS_MORE_ITEMS" -> amount == null ? message(problem)
                    : "Add " + amount.intValue() + " more eligible item(s) to use this code.";
            default -> message(problem);
        };
        return new ApiException(ErrorCode.COUPON_REJECTED, text);
    }

    /** Customer-facing reason. The bag shows its own translated text for the same codes. */
    static String message(String problem) {
        return switch (problem) {
            case "NOT_STARTED" -> "This code isn't active yet.";
            case "EXPIRED" -> "This code has expired.";
            case "USED_UP" -> "This code has been fully used.";
            case "SIGN_IN_REQUIRED" -> "Sign in to use this code.";
            case "LIMIT_REACHED" -> "You've already used this code.";
            case "LEVEL_REQUIRED" -> "This code is for a higher Block & Sole Rewards level.";
            case "NOT_FIRST_ORDER" -> "This code is for your first order.";
            case "NOT_ELIGIBLE" -> "This code doesn't apply to the items in your bag.";
            case "MIN_SPEND" -> "Your bag doesn't reach this code's minimum spend yet.";
            case "NEEDS_MORE_ITEMS" -> "Add more eligible items to use this code.";
            case "EMPTY_BAG" -> "Add something to your bag before using a code.";
            case "BETTER_OFFER" -> "Your bag already gets a better offer that can't be combined with this code.";
            default -> "This code isn't valid.";
        };
    }

    static String normalise(String code) {
        return code == null ? "" : code.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    static String emailHash(String email) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(email.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
