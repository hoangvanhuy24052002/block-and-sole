package com.blockandsole.rewards;

import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Block & Sole Rewards (spec section 16): a points account per customer and its append-only ledger.
 * <ul>
 *   <li>Levels follow spend (merchandise after discounts) on orders delivered or collected in the last 12 months.</li>
 *   <li>Points are posted when an order is delivered or collected, at the level's rate, rounded down, and
 *       taken back in proportion to what is refunded. Points spent on an order come back in the same proportion.</li>
 *   <li>Every balance change locks the account row first, so two checkouts never spend the same points.</li>
 * </ul>
 * Only accounts with the CUSTOMER role take part. Callers hold the order's lock where an order is involved.
 */
@Service
public class RewardsService {

    private static final Logger log = LoggerFactory.getLogger(RewardsService.class);
    /** Birthdays and monthly limits follow the store's home time zone. */
    static final ZoneId STORE_ZONE = ZoneId.of("America/Toronto");
    /** The most one manual adjustment may add or remove. */
    public static final int MAX_ADJUSTMENT = 10_000;

    private final JdbcClient jdbc;
    private final Clock clock;

    RewardsService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    // --- the program -------------------------------------------------------------------------------

    /** Levels from the lowest. {@code code} is what promotions and coupons store. */
    public enum Level {
        STARTER("Starter"), STREET("Street Member"), GOLD("Gold Sole"), ELITE("Elite Collector");

        private final String label;

        Level(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public boolean freeStandard() {
            return this != STARTER;
        }

        public boolean freeExpress() {
            return this == ELITE;
        }
    }

    /** The program's values, read from settings in one query. {@code spend} and {@code rate} are per level. */
    public record Program(Map<Level, BigDecimal> spend, Map<Level, Integer> rate, int redeemPoints, BigDecimal redeemValue,
                          int maxPercent, int signupBonus, int birthdayBonus, int reviewBonus, int reviewMonthlyLimit,
                          int expiryMonths) {

        Level levelFor(BigDecimal spent) {
            Level level = Level.STARTER;
            for (Level l : Level.values()) {
                if (spent.compareTo(spend.get(l)) >= 0) {
                    level = l;
                }
            }
            return level;
        }

        /** What {@code points} are worth when spent: whole reward steps only. */
        public BigDecimal value(int points) {
            return redeemValue.multiply(BigDecimal.valueOf(points / redeemPoints)).setScale(2, RoundingMode.HALF_UP);
        }
    }

    @Transactional(readOnly = true)
    public Program program() {
        Map<String, String> s = new HashMap<>();
        jdbc.sql("SELECT setting_key, value FROM setting WHERE setting_key LIKE 'rewards.%'")
                .query((rs, n) -> s.put(rs.getString(1), rs.getString(2).trim())).list();
        Map<Level, BigDecimal> spend = Map.of(Level.STARTER, BigDecimal.ZERO,
                Level.STREET, decimal(s, "rewards.spend.street", "250"), Level.GOLD, decimal(s, "rewards.spend.gold", "600"),
                Level.ELITE, decimal(s, "rewards.spend.elite", "1200"));
        Map<Level, Integer> rate = Map.of(Level.STARTER, integer(s, "rewards.points-per-dollar.starter", 10),
                Level.STREET, integer(s, "rewards.points-per-dollar.street", 12),
                Level.GOLD, integer(s, "rewards.points-per-dollar.gold", 14),
                Level.ELITE, integer(s, "rewards.points-per-dollar.elite", 16));
        return new Program(spend, rate, Math.max(1, integer(s, "rewards.redeem-points", 1000)),
                decimal(s, "rewards.redeem-value", "5.00"), integer(s, "rewards.redeem-max-percent", 50),
                integer(s, "rewards.bonus.signup", 500), integer(s, "rewards.bonus.birthday", 1000),
                integer(s, "rewards.bonus.review", 100), integer(s, "rewards.bonus.review-monthly-limit", 5),
                Math.max(1, integer(s, "rewards.expiry-months", 12)));
    }

    private static BigDecimal decimal(Map<String, String> s, String key, String fallback) {
        String v = s.getOrDefault(key, fallback);
        return new BigDecimal(v.isEmpty() ? fallback : v);
    }

    private static int integer(Map<String, String> s, String key, int fallback) {
        String v = s.get(key);
        return v == null || v.isEmpty() ? fallback : Integer.parseInt(v);
    }

    // --- who takes part ----------------------------------------------------------------------------

    /**
     * The shopper as pricing sees them. {@code level} and {@code balance} are set for rewards members (accounts
     * with the CUSTOMER role) only; {@code signedIn} is true for any account.
     */
    public record Member(boolean signedIn, Level level, int balance) {
        public static final Member GUEST = new Member(false, null, 0);

        /** -1 for guests and accounts outside the program, then 0 (Starter) to 3 (Elite Collector). */
        public int rank() {
            return level == null ? -1 : level.ordinal();
        }
    }

    @Transactional(readOnly = true)
    public Member member(Long userId) {
        if (userId == null) {
            return Member.GUEST;
        }
        if (!isCustomer(userId)) {
            return new Member(true, null, 0);
        }
        return new Member(true, program().levelFor(spend(userId)), balance(userId));
    }

    private boolean isCustomer(long userId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM user_role WHERE user_id = :u AND role_code = 'CUSTOMER')")
                .param("u", userId).query(Boolean.class).single();
    }

    int balance(long userId) {
        return jdbc.sql("SELECT balance FROM loyalty_account WHERE user_id = :u").param("u", userId)
                .query(Integer.class).optional().orElse(0);
    }

    /**
     * Spend that counts for the level: points-earning orders posted in the last 12 months, less what was
     * refunded on them (a refund counts against the month the order was posted in).
     */
    BigDecimal spend(long userId) {
        BigDecimal s = jdbc.sql("""
                        SELECT COALESCE(SUM(t.spend), 0) FROM loyalty_transaction t
                        JOIN loyalty_transaction e ON e.order_id = t.order_id AND e.kind = 'EARN'
                        WHERE t.user_id = :u AND t.kind IN ('EARN', 'EARN_REVERSAL') AND e.created_at > :since
                        """)
                .param("u", userId).param("since", Timestamp.from(yearAgo()))
                .query(BigDecimal.class).single();
        return s.max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
    }

    private Instant yearAgo() {
        return ZonedDateTime.ofInstant(clock.instant(), STORE_ZONE).minusMonths(12).toInstant();
    }

    // --- the ledger --------------------------------------------------------------------------------

    /** One ledger row to write. {@code activity}: counts as earning or spending for expiry. */
    private record Entry(long userId, String kind, int points, BigDecimal spend, Long orderId, String ref, String note,
                         Long createdBy, boolean activity) {
    }

    /**
     * Locks the account (creating it at zero) and writes one row. Returns false, changing nothing, when a
     * once-only row (an order's points, the sign-up bonus, a ref) is there already. Throws when the balance
     * would go below zero.
     */
    private boolean post(Entry e) {
        jdbc.sql("INSERT INTO loyalty_account (user_id) VALUES (:u) ON CONFLICT (user_id) DO NOTHING")
                .param("u", e.userId()).update();
        int balance = jdbc.sql("SELECT balance FROM loyalty_account WHERE user_id = :u FOR UPDATE")
                .param("u", e.userId()).query(Integer.class).single();
        int after = balance + e.points();
        if (after < 0) {
            throw new ApiException(ErrorCode.CHECKOUT_CHANGED, "You don't have enough points for that any more.");
        }
        Instant now = clock.instant();
        Optional<Long> id = jdbc.sql("""
                        INSERT INTO loyalty_transaction (user_id, kind, points, balance_after, spend, order_id, ref, note,
                            created_by, created_at)
                        VALUES (:u, :kind, :points, :after, :spend, :order, :ref, :note, :by, :now)
                        ON CONFLICT DO NOTHING RETURNING id
                        """)
                .param("u", e.userId()).param("kind", e.kind()).param("points", e.points()).param("after", after)
                .param("spend", e.spend() == null ? BigDecimal.ZERO : e.spend())
                .param("order", e.orderId(), java.sql.Types.BIGINT).param("ref", e.ref()).param("note", e.note())
                .param("by", e.createdBy(), java.sql.Types.BIGINT).param("now", Timestamp.from(now))
                .query(Long.class).optional();
        if (id.isEmpty()) {
            return false;
        }
        jdbc.sql("""
                        UPDATE loyalty_account SET balance = :b, updated_at = :now,
                            last_activity_at = CASE WHEN :activity THEN :now ELSE last_activity_at END
                        WHERE user_id = :u
                        """)
                .param("b", after).param("now", Timestamp.from(now)).param("activity", e.activity())
                .param("u", e.userId()).update();
        return true;
    }

    // --- orders ------------------------------------------------------------------------------------

    private record OrderFacts(long id, String number, Long userId, String status, BigDecimal total, BigDecimal refunded,
                              BigDecimal merchandise, int rewardPoints, String paymentStatus) {
    }

    private Optional<OrderFacts> order(long orderId) {
        return jdbc.sql("""
                        SELECT o.id, o.order_number, o.user_id, o.status, o.total, o.refunded_total, o.reward_points, o.payment_status,
                               (SELECT COALESCE(SUM(line_total), 0) FROM order_item WHERE order_id = o.id) AS merchandise
                        FROM customer_order o WHERE o.id = :o
                        """)
                .param("o", orderId)
                .query((rs, n) -> new OrderFacts(rs.getLong("id"), rs.getString("order_number"), (Long) rs.getObject("user_id"),
                        rs.getString("status"), rs.getBigDecimal("total"), rs.getBigDecimal("refunded_total"),
                        rs.getBigDecimal("merchandise"), rs.getInt("reward_points"), rs.getString("payment_status")))
                .optional();
    }

    /** Spends points on an order being placed. Throws {@code CHECKOUT_CHANGED} when the balance is too low now. */
    @Transactional
    public void redeem(long userId, long orderId, int points, String orderNumber) {
        if (points <= 0) {
            return;
        }
        post(new Entry(userId, "REDEEM", -points, null, orderId, null, "Spent on order " + orderNumber, null, true));
    }

    /**
     * Takes an order's points again after expiry gave them back (a payment arrived late). Throws
     * {@code CHECKOUT_CHANGED} when the balance no longer covers them.
     */
    @Transactional
    public void redeemAgain(long orderId) {
        order(orderId).filter(o -> o.userId() != null && o.rewardPoints() > 0).ifPresent(o -> {
            int missing = o.rewardPoints() - held(orderId);
            if (missing > 0 && !post(new Entry(o.userId(), "REDEEM", -missing, null, orderId, "late:" + orderId,
                    "Spent on order " + o.number() + " (payment arrived late)", null, true))) {
                // Never let the discount go through without the points.
                throw new IllegalStateException("Points for order " + o.number() + " were not taken again");
            }
        });
    }

    /** Points still spent on an order: taken minus given back. */
    private int held(long orderId) {
        return -jdbc.sql("SELECT COALESCE(SUM(points), 0) FROM loyalty_transaction WHERE order_id = :o AND kind IN ('REDEEM', 'REDEEM_RETURN')")
                .param("o", orderId).query(Integer.class).single();
    }

    /** An unpaid order expired or was cancelled: every point spent on it comes back. */
    @Transactional
    public void release(long orderId, String why) {
        order(orderId).filter(o -> o.userId() != null).ifPresent(o -> {
            int held = held(orderId);
            if (held > 0) {
                post(new Entry(o.userId(), "REDEEM_RETURN", held, null, orderId, null, why, null, false));
            }
        });
    }

    /**
     * The order was delivered or collected: posts its points once, at the customer's level before this order,
     * then settles any refund already made. Guests, staff accounts and free orders earn nothing.
     */
    @Transactional
    public void orderCompleted(long orderId) {
        Optional<OrderFacts> found = order(orderId);
        if (found.isEmpty() || found.get().userId() == null || found.get().total().signum() <= 0 || !isCustomer(found.get().userId())) {
            return;
        }
        OrderFacts o = found.get();
        Program p = program();
        Level level = p.levelFor(spend(o.userId()));
        int points = o.merchandise().multiply(BigDecimal.valueOf(p.rate().get(level))).setScale(0, RoundingMode.DOWN).intValueExact();
        BigDecimal spend = o.merchandise().setScale(2, RoundingMode.HALF_UP);
        if (points > 0 || spend.signum() > 0) {
            boolean posted = post(new Entry(o.userId(), "EARN", points, spend, orderId, null,
                    "Order " + o.number() + " (" + level.label() + ", " + p.rate().get(level) + " points per $1)", null, true));
            if (posted) {
                log.info("Order {}: {} point(s) posted", o.number(), points);
            }
        }
        refunded(orderId);
    }

    /**
     * Money was refunded on the order: takes back the same share of the points it earned (never below a zero
     * balance) and gives back the same share of the points spent on it. Safe to call again: it settles the
     * difference from what was posted before.
     */
    @Transactional
    public void refunded(long orderId) {
        Optional<OrderFacts> found = order(orderId);
        if (found.isEmpty() || found.get().userId() == null) {
            return;
        }
        OrderFacts o = found.get();
        // An order the points paid entirely has no money to share out: it is refunded or it is not.
        boolean free = o.total().signum() <= 0;
        if (free && !"REFUNDED".equals(o.paymentStatus())) {
            return;
        }
        BigDecimal share = free ? BigDecimal.ONE : o.refunded().min(o.total()).divide(o.total(), 10, RoundingMode.HALF_UP);
        // Points spent on the order: give back the refunded share.
        if (o.rewardPoints() > 0) {
            int keep = o.rewardPoints() - share.multiply(BigDecimal.valueOf(o.rewardPoints())).setScale(0, RoundingMode.HALF_UP).intValue();
            int back = held(orderId) - keep;
            if (back > 0) {
                post(new Entry(o.userId(), "REDEEM_RETURN", back, null, orderId, null,
                        "Given back: refund on order " + o.number(), null, false));
            }
        }
        // Points earned on the order: take back the refunded share.
        record Earned(int points, BigDecimal spend, int taken, BigDecimal spendTaken) {
        }
        Optional<Earned> earnedRow = jdbc.sql("""
                        SELECT COALESCE(SUM(points) FILTER (WHERE kind = 'EARN'), 0) AS points,
                               COALESCE(SUM(spend) FILTER (WHERE kind = 'EARN'), 0) AS spend,
                               COALESCE(-SUM(points) FILTER (WHERE kind = 'EARN_REVERSAL'), 0) AS taken,
                               COALESCE(-SUM(spend) FILTER (WHERE kind = 'EARN_REVERSAL'), 0) AS spend_taken
                        FROM loyalty_transaction WHERE order_id = :o
                        HAVING COUNT(*) FILTER (WHERE kind = 'EARN') > 0
                        """)
                .param("o", orderId)
                .query((rs, n) -> new Earned(rs.getInt("points"), rs.getBigDecimal("spend"), rs.getInt("taken"),
                        rs.getBigDecimal("spend_taken")))
                .optional();
        if (earnedRow.isEmpty()) {
            return;
        }
        Earned e = earnedRow.get();
        int takePoints = Math.max(0, share.multiply(BigDecimal.valueOf(e.points())).setScale(0, RoundingMode.HALF_UP).intValue() - e.taken());
        BigDecimal takeSpend = e.spend().multiply(share).setScale(2, RoundingMode.HALF_UP).subtract(e.spendTaken()).max(BigDecimal.ZERO);
        // Points already spent elsewhere are not taken below zero.
        takePoints = Math.min(takePoints, balance(o.userId()));
        if (takePoints == 0 && takeSpend.signum() == 0) {
            return;
        }
        post(new Entry(o.userId(), "EARN_REVERSAL", -takePoints, takeSpend.negate(), orderId, null,
                "Taken back: refund on order " + o.number(), null, false));
    }

    // --- bonuses -----------------------------------------------------------------------------------

    /**
     * The account confirmed its email: the sign-up bonus (once), and the customer's delivered or collected guest
     * orders from the last 12 months with the same email join the account and earn points (D79).
     */
    @Transactional
    public void welcome(long userId, String email) {
        if (!isCustomer(userId)) {
            return;
        }
        Program p = program();
        if (p.signupBonus() > 0) {
            post(new Entry(userId, "SIGNUP", p.signupBonus(), null, null, null, "Welcome to Block & Sole Rewards", null, true));
        }
        List<Long> linked = jdbc.sql("""
                        UPDATE customer_order SET user_id = :u, updated_at = now()
                        WHERE user_id IS NULL AND lower(email) = lower(:e) AND status IN ('DELIVERED', 'COLLECTED')
                          AND created_at > :since
                        RETURNING id
                        """)
                .param("u", userId).param("e", email).param("since", Timestamp.from(yearAgo()))
                .query(Long.class).list();
        linked.stream().sorted().forEach(this::orderCompleted);
        if (!linked.isEmpty()) {
            log.info("Account {}: {} guest order(s) joined the account", userId, linked.size());
        }
    }

    /**
     * Points for a new review of a product the customer bought (the caller checks that), once per product and
     * at most the monthly limit. The rating plays no part. Returns the points given, or 0.
     */
    @Transactional
    public int reviewed(long userId, long productId, String productName) {
        if (!isCustomer(userId)) {
            return 0;
        }
        Program p = program();
        if (p.reviewBonus() <= 0) {
            return 0;
        }
        Instant monthStart = ZonedDateTime.ofInstant(clock.instant(), STORE_ZONE).withDayOfMonth(1).toLocalDate()
                .atStartOfDay(STORE_ZONE).toInstant();
        int thisMonth = jdbc.sql("SELECT COUNT(*) FROM loyalty_transaction WHERE user_id = :u AND kind = 'REVIEW' AND created_at >= :m")
                .param("u", userId).param("m", Timestamp.from(monthStart)).query(Integer.class).single();
        if (thisMonth >= p.reviewMonthlyLimit()) {
            return 0;
        }
        boolean posted = post(new Entry(userId, "REVIEW", p.reviewBonus(), null, null, "review:" + productId,
                "Review of " + productName, null, true));
        return posted ? p.reviewBonus() : 0;
    }

    /** Whether the account got points for reviewing this product. */
    @Transactional(readOnly = true)
    public boolean reviewRewarded(long userId, long productId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM loyalty_transaction WHERE user_id = :u AND ref = :r)")
                .param("u", userId).param("r", "review:" + productId).query(Boolean.class).single();
    }

    /**
     * Gives the birthday bonus to customers whose birthday month it is (store time zone) and who have not had it
     * this year. Accounts need a confirmed email. Returns how many got it.
     */
    @Transactional
    public int birthdays() {
        Program p = program();
        if (p.birthdayBonus() <= 0) {
            return 0;
        }
        LocalDate today = LocalDate.ofInstant(clock.instant(), STORE_ZONE);
        String ref = "birthday:" + today.getYear();
        List<Long> due = jdbc.sql("""
                        SELECT u.id FROM app_user u
                        JOIN customer_profile cp ON cp.user_id = u.id
                        JOIN user_role r ON r.user_id = u.id AND r.role_code = 'CUSTOMER'
                        WHERE u.email_verified_at IS NOT NULL AND u.status = 'ACTIVE'
                          AND EXTRACT(MONTH FROM cp.birth_date) = :m
                          AND NOT EXISTS (SELECT 1 FROM loyalty_transaction t WHERE t.user_id = u.id AND t.ref = :ref)
                        ORDER BY u.id LIMIT 200
                        """)
                .param("m", today.getMonthValue()).param("ref", ref).query(Long.class).list();
        int given = 0;
        for (long userId : due) {
            if (post(new Entry(userId, "BIRTHDAY", p.birthdayBonus(), null, null, ref, "Happy birthday from Block & Sole", null, true))) {
                given++;
            }
        }
        if (given > 0) {
            log.info("Birthday points for {} customer(s)", given);
        }
        return given;
    }

    /** Points of accounts with no earning or spending for the configured months expire. Returns how many accounts. */
    @Transactional
    public int expire() {
        Program p = program();
        Instant cutoff = ZonedDateTime.ofInstant(clock.instant(), STORE_ZONE).minusMonths(p.expiryMonths()).toInstant();
        List<Long> due = jdbc.sql("""
                        SELECT user_id FROM loyalty_account WHERE balance > 0 AND last_activity_at < :cutoff
                        ORDER BY user_id LIMIT 200 FOR UPDATE SKIP LOCKED
                        """)
                .param("cutoff", Timestamp.from(cutoff)).query(Long.class).list();
        for (long userId : due) {
            int balance = balance(userId);
            if (balance > 0) {
                post(new Entry(userId, "EXPIRE", -balance, null, null, null,
                        "Expired after " + p.expiryMonths() + " months without earning or spending", null, false));
            }
        }
        if (!due.isEmpty()) {
            log.info("Points expired on {} account(s)", due.size());
        }
        return due.size();
    }

    /** Staff add or remove points with a reason the customer sees. Never below zero. */
    @Transactional
    public void adjust(long userId, int points, String reason, long staffId) {
        if (!isCustomer(userId)) {
            throw ApiException.notFound("Customer");
        }
        if (points == 0 || Math.abs(points) > MAX_ADJUSTMENT) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Check the points.", List.of(
                    new com.blockandsole.shared.error.Problems.FieldErrorDto("points", "INVALID",
                            "Enter a number from -" + MAX_ADJUSTMENT + " to " + MAX_ADJUSTMENT + ", not 0.")));
        }
        if (balance(userId) + points < 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Check the points.", List.of(
                    new com.blockandsole.shared.error.Problems.FieldErrorDto("points", "TOO_MANY",
                            "The customer has only " + balance(userId) + " points.")));
        }
        // Points given count as activity: on an account nobody used for long they would expire within the hour.
        post(new Entry(userId, "ADJUST", points, null, null, null, reason, staffId, points > 0));
    }

    // --- reading -----------------------------------------------------------------------------------

    /** One ledger row as the customer (or staff) sees it. {@code orderNumber} links the order when there is one. */
    public record Activity(long id, String kind, int points, int balanceAfter, String note, String orderNumber,
                           Instant createdAt) {
    }

    @Transactional(readOnly = true)
    public List<Activity> history(long userId, int page, int pageSize) {
        return jdbc.sql("""
                        SELECT t.id, t.kind, t.points, t.balance_after, t.note, o.order_number, t.created_at
                        FROM loyalty_transaction t LEFT JOIN customer_order o ON o.id = t.order_id
                        WHERE t.user_id = :u AND t.points <> 0 ORDER BY t.id DESC LIMIT :limit OFFSET :offset
                        """)
                .param("u", userId).param("limit", pageSize).param("offset", (Math.max(1, page) - 1L) * pageSize)
                .query((rs, n) -> new Activity(rs.getLong("id"), rs.getString("kind"), rs.getInt("points"),
                        rs.getInt("balance_after"), rs.getString("note"), rs.getString("order_number"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
    }

    @Transactional(readOnly = true)
    public long historyCount(long userId) {
        return jdbc.sql("SELECT COUNT(*) FROM loyalty_transaction WHERE user_id = :u AND points <> 0")
                .param("u", userId).query(Long.class).single();
    }

    /** When the points expire if nothing happens before, or null with no points. */
    @Transactional(readOnly = true)
    public Instant expiresAt(long userId) {
        return jdbc.sql("SELECT last_activity_at FROM loyalty_account WHERE user_id = :u AND balance > 0")
                .param("u", userId).query(Timestamp.class).optional()
                .map(t -> ZonedDateTime.ofInstant(t.toInstant(), STORE_ZONE).plusMonths(program().expiryMonths()).toInstant())
                .orElse(null);
    }

    /** Points posted (net of refunds) for an order, or null when it has earned none yet. */
    @Transactional(readOnly = true)
    public Integer earnedOn(long orderId) {
        return jdbc.sql("""
                        SELECT CASE WHEN COUNT(*) FILTER (WHERE kind = 'EARN') = 0 THEN NULL ELSE COALESCE(SUM(points), 0)::INT END
                        FROM loyalty_transaction WHERE order_id = :o AND kind IN ('EARN', 'EARN_REVERSAL')
                        """)
                .param("o", orderId).query((rs, n) -> (Integer) rs.getObject(1)).single();
    }

    @Transactional(readOnly = true)
    public boolean takesPart(long userId) {
        return isCustomer(userId);
    }

    @Transactional(readOnly = true)
    public BigDecimal spendOf(long userId) {
        return spend(userId);
    }
}
