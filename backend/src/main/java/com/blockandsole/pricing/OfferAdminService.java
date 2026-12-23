package com.blockandsole.pricing;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.pricing.OfferAdminApi.CouponInput;
import com.blockandsole.pricing.OfferAdminApi.CouponView;
import com.blockandsole.pricing.OfferAdminApi.OfferPage;
import com.blockandsole.pricing.OfferAdminApi.OfferRow;
import com.blockandsole.pricing.OfferAdminApi.PromotionInput;
import com.blockandsole.pricing.OfferAdminApi.PromotionView;
import com.blockandsole.pricing.OfferAdminApi.TargetInput;
import com.blockandsole.pricing.OfferAdminApi.TargetOption;
import com.blockandsole.pricing.OfferAdminApi.TargetView;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creating and editing coupons and automatic promotions. Both are checked the same way; every change is
 * version-checked and audited. A coupon or promotion that a checkout or an order used is never deleted,
 * only paused, so orders and the audit log stay whole. Usage counts are never edited here: they change
 * only through {@link CouponService#claim} and {@link CouponService#release}.
 */
@Service
public class OfferAdminService {

    static final int MAX_PAGE_SIZE = 100;
    private static final Pattern CODE = Pattern.compile("^[A-Z0-9][A-Z0-9-]{2,39}$");
    private static final Set<String> STATUSES = Set.of("LIVE", "SCHEDULED", "ENDED", "PAUSED", "USED_UP");

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final Clock clock;

    OfferAdminService(JdbcClient jdbc, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    /** The parts both kinds share, already checked. */
    private record Rule(String type, BigDecimal value, Integer buy, Integer get, Instant startsAt, Instant endsAt,
                        BigDecimal minSpend, boolean membersOnly, boolean includeReleases, boolean active,
                        List<TargetInput> targets) {
    }

    // --- coupons ---------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public OfferPage coupons(String query, String status, int page, int pageSize) {
        return page("coupon", query, status, page, pageSize);
    }

    @Transactional(readOnly = true)
    public CouponView coupon(long id) {
        return jdbc.sql("""
                        SELECT c.*, (SELECT count(*) FROM coupon_redemption r WHERE r.coupon_id = c.id AND r.status = 'REDEEMED') AS paid,
                               EXISTS (SELECT 1 FROM coupon_redemption r WHERE r.coupon_id = c.id)
                                   OR EXISTS (SELECT 1 FROM customer_order o WHERE o.coupon_id = c.id) AS used
                        FROM coupon c WHERE c.id = :id
                        """)
                .param("id", id)
                .query((rs, n) -> new CouponView(rs.getLong("id"), rs.getString("code"), rs.getString("description"),
                        rs.getString("type"), rs.getBigDecimal("value"), (Integer) rs.getObject("buy_quantity"),
                        (Integer) rs.getObject("get_quantity"), instant(rs, "starts_at"), instant(rs, "ends_at"),
                        (Integer) rs.getObject("total_limit"), (Integer) rs.getObject("per_customer_limit"),
                        rs.getBigDecimal("min_spend"), rs.getBoolean("first_order_only"), rs.getBoolean("members_only"),
                        rs.getBoolean("include_releases"), rs.getBoolean("stackable"), rs.getBoolean("active"),
                        rs.getInt("times_used"), rs.getLong("paid"), status(rs, true), targets("coupon", id),
                        !rs.getBoolean("used"), rs.getLong("version"), rs.getString("min_level")))
                .optional().orElseThrow(() -> ApiException.notFound("Coupon"));
    }

    @Transactional
    public CouponView createCoupon(CouponInput in, long actorId) {
        Rule rule = check(in.type(), in.value(), in.buyQuantity(), in.getQuantity(), in.startsAt(), in.endsAt(),
                in.minSpend(), in.membersOnly(), in.includeReleases(), in.active(), in.targets(),
                couponErrors(in, null, 0));
        String code = CouponService.normalise(in.code());
        long id = jdbc.sql("""
                        INSERT INTO coupon (code, description, type, value, buy_quantity, get_quantity, starts_at, ends_at,
                            total_limit, per_customer_limit, min_spend, first_order_only, members_only, include_releases,
                            stackable, active, min_level)
                        VALUES (:code, :description, :type, :value, :buy, :get, :starts, :ends, :total, :perCustomer,
                            :minSpend, :firstOrder, :members, :releases, :stackable, :active, :minLevel)
                        RETURNING id
                        """)
                .params(couponParams(in, code, rule)).query(Long.class).single();
        writeTargets("coupon", id, rule.targets());
        audit.record(actorId, new Change("coupon.create", "coupon", id, "Added coupon " + code, null, couponSnapshot(id)));
        return coupon(id);
    }

    @Transactional
    public CouponView updateCoupon(long id, CouponInput in, long actorId) {
        Map<String, Object> before = lock("coupon", id, in.version());
        int used = jdbc.sql("SELECT times_used FROM coupon WHERE id = :id").param("id", id).query(Integer.class).single();
        Rule rule = check(in.type(), in.value(), in.buyQuantity(), in.getQuantity(), in.startsAt(), in.endsAt(),
                in.minSpend(), in.membersOnly(), in.includeReleases(), in.active(), in.targets(),
                couponErrors(in, id, used));
        String code = CouponService.normalise(in.code());
        jdbc.sql("""
                        UPDATE coupon SET code = :code, description = :description, type = :type, value = :value,
                            buy_quantity = :buy, get_quantity = :get, starts_at = :starts, ends_at = :ends,
                            total_limit = :total, per_customer_limit = :perCustomer, min_spend = :minSpend,
                            first_order_only = :firstOrder, members_only = :members, include_releases = :releases,
                            stackable = :stackable, active = :active, min_level = :minLevel, version = version + 1,
                            updated_at = now()
                        WHERE id = :id
                        """)
                .params(couponParams(in, code, rule)).param("id", id).update();
        writeTargets("coupon", id, rule.targets());
        Map<String, Object> after = couponSnapshot(id);
        if (!before.equals(after)) {
            audit.record(actorId, new Change("coupon.update", "coupon", id, "Changed coupon " + code, before, after));
        }
        return coupon(id);
    }

    @Transactional
    public void deleteCoupon(long id, long version, long actorId) {
        Map<String, Object> before = lock("coupon", id, version);
        boolean used = jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM coupon_redemption WHERE coupon_id = :id)
                            OR EXISTS (SELECT 1 FROM customer_order WHERE coupon_id = :id)
                        """).param("id", id).query(Boolean.class).single();
        if (used) {
            throw new ApiException(ErrorCode.IN_USE, "This coupon has been used at checkout. Pause it instead.");
        }
        jdbc.sql("DELETE FROM coupon WHERE id = :id").param("id", id).update();
        audit.record(actorId, new Change("coupon.delete", "coupon", id, "Deleted coupon " + before.get("code"), before, null));
    }

    // --- promotions ------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public OfferPage promotions(String query, String status, int page, int pageSize) {
        return page("promotion", query, status, page, pageSize);
    }

    @Transactional(readOnly = true)
    public PromotionView promotion(long id) {
        return jdbc.sql("""
                        SELECT p.*, s.paid, s.given, EXISTS (SELECT 1 FROM customer_order o WHERE o.promotion_id = p.id) AS used
                        FROM promotion p,
                        LATERAL (SELECT count(*) AS paid, coalesce(sum(o.promotion_discount), 0) AS given
                                 FROM customer_order o WHERE o.promotion_id = p.id AND o.paid_at IS NOT NULL) s
                        WHERE p.id = :id
                        """)
                .param("id", id)
                .query((rs, n) -> new PromotionView(rs.getLong("id"), rs.getString("name"), rs.getString("description"),
                        rs.getString("type"), rs.getBigDecimal("value"), (Integer) rs.getObject("buy_quantity"),
                        (Integer) rs.getObject("get_quantity"), instant(rs, "starts_at"), instant(rs, "ends_at"),
                        rs.getBigDecimal("min_spend"), rs.getBoolean("members_only"), rs.getBoolean("include_releases"),
                        rs.getBoolean("active"), rs.getLong("paid"), rs.getBigDecimal("given").setScale(2),
                        status(rs, false), targets("promotion", id), !rs.getBoolean("used"), rs.getLong("version"),
                        rs.getString("min_level"), rs.getString("early_level"), instant(rs, "early_starts_at")))
                .optional().orElseThrow(() -> ApiException.notFound("Promotion"));
    }

    @Transactional
    public PromotionView createPromotion(PromotionInput in, long actorId) {
        Rule rule = check(in.type(), in.value(), in.buyQuantity(), in.getQuantity(), in.startsAt(), in.endsAt(),
                in.minSpend(), in.membersOnly(), in.includeReleases(), in.active(), in.targets(), earlyAccessErrors(in));
        long id = jdbc.sql("""
                        INSERT INTO promotion (name, description, type, value, buy_quantity, get_quantity, starts_at,
                            ends_at, min_spend, members_only, include_releases, active, min_level, early_level, early_starts_at)
                        VALUES (:name, :description, :type, :value, :buy, :get, :starts, :ends, :minSpend, :members,
                            :releases, :active, :minLevel, :earlyLevel, :earlyStarts)
                        RETURNING id
                        """)
                .params(promotionParams(in, rule)).query(Long.class).single();
        writeTargets("promotion", id, rule.targets());
        audit.record(actorId, new Change("promotion.create", "promotion", id, "Added promotion " + in.name().trim(), null,
                promotionSnapshot(id)));
        return promotion(id);
    }

    @Transactional
    public PromotionView updatePromotion(long id, PromotionInput in, long actorId) {
        Map<String, Object> before = lock("promotion", id, in.version());
        Rule rule = check(in.type(), in.value(), in.buyQuantity(), in.getQuantity(), in.startsAt(), in.endsAt(),
                in.minSpend(), in.membersOnly(), in.includeReleases(), in.active(), in.targets(), earlyAccessErrors(in));
        jdbc.sql("""
                        UPDATE promotion SET name = :name, description = :description, type = :type, value = :value,
                            buy_quantity = :buy, get_quantity = :get, starts_at = :starts, ends_at = :ends,
                            min_spend = :minSpend, members_only = :members, include_releases = :releases,
                            active = :active, min_level = :minLevel, early_level = :earlyLevel,
                            early_starts_at = :earlyStarts, version = version + 1, updated_at = now()
                        WHERE id = :id
                        """)
                .params(promotionParams(in, rule)).param("id", id).update();
        writeTargets("promotion", id, rule.targets());
        Map<String, Object> after = promotionSnapshot(id);
        if (!before.equals(after)) {
            audit.record(actorId, new Change("promotion.update", "promotion", id, "Changed promotion " + in.name().trim(),
                    before, after));
        }
        return promotion(id);
    }

    @Transactional
    public void deletePromotion(long id, long version, long actorId) {
        Map<String, Object> before = lock("promotion", id, version);
        boolean used = jdbc.sql("SELECT EXISTS (SELECT 1 FROM customer_order WHERE promotion_id = :id)")
                .param("id", id).query(Boolean.class).single();
        if (used) {
            throw new ApiException(ErrorCode.IN_USE, "Orders have used this promotion. Pause it instead.");
        }
        jdbc.sql("DELETE FROM promotion WHERE id = :id").param("id", id).update();
        audit.record(actorId, new Change("promotion.delete", "promotion", id, "Deleted promotion " + before.get("name"),
                before, null));
    }

    // --- targets ---------------------------------------------------------------------------------

    /** Products (any status), brands and categories whose name matches, for the target picker. At most 20. */
    @Transactional(readOnly = true)
    public List<TargetOption> targetOptions(String type, String query) {
        String q = "%" + (query == null ? "" : query.trim().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")) + "%";
        String sql = switch (type) {
            case "PRODUCT" -> """
                    SELECT p.id, p.name || ' (' || b.name || ')' AS name FROM product p JOIN brand b ON b.id = p.brand_id
                    WHERE p.status <> 'ARCHIVED' AND (lower(p.name) LIKE :q OR lower(b.name) LIKE :q)
                    ORDER BY lower(p.name) LIMIT 20""";
            case "BRAND" -> "SELECT id, name FROM brand WHERE lower(name) LIKE :q ORDER BY lower(name) LIMIT 20";
            case "CATEGORY" -> """
                    SELECT c.id, coalesce(parent.name || ' / ', '') || c.name AS name FROM category c
                    LEFT JOIN category parent ON parent.id = c.parent_id
                    WHERE lower(c.name) LIKE :q OR lower(c.path) LIKE :q ORDER BY c.path LIMIT 20""";
            default -> throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choose products, brands or categories.");
        };
        return jdbc.sql(sql).param("q", q).query((rs, n) -> new TargetOption(type, rs.getLong("id"), rs.getString("name")))
                .list();
    }

    // --- shared ----------------------------------------------------------------------------------

    private OfferPage page(String table, String query, String status, int page, int pageSize) {
        int size = Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);
        int p = Math.max(page, 1);
        boolean coupon = table.equals("coupon");
        List<String> where = new ArrayList<>();
        Map<String, Object> params = new HashMap<>();
        if (query != null && !query.isBlank()) {
            where.add(coupon ? "(c.code ILIKE :q OR c.description ILIKE :q)" : "(c.name ILIKE :q OR c.description ILIKE :q)");
            params.put("q", "%" + query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        if (status != null && !status.isBlank()) {
            if (!STATUSES.contains(status)) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Unknown status filter.");
            }
            where.add(statusSql(status, coupon));
            params.put("now", Timestamp.from(clock.instant()));
        }
        String filter = where.isEmpty() ? "" : " WHERE " + String.join(" AND ", where);
        long total = jdbc.sql("SELECT count(*) FROM " + table + " c" + filter).params(params).query(Long.class).single();
        String usage = coupon
                ? "(SELECT count(*) FROM coupon_redemption r WHERE r.coupon_id = c.id AND r.status = 'REDEEMED') AS paid, NULL::numeric AS given"
                : "(SELECT count(*) FROM customer_order o WHERE o.promotion_id = c.id AND o.paid_at IS NOT NULL) AS paid, "
                        + "(SELECT coalesce(sum(o.promotion_discount), 0) FROM customer_order o WHERE o.promotion_id = c.id AND o.paid_at IS NOT NULL) AS given";
        List<OfferRow> rows = jdbc.sql("SELECT c.*, " + usage + " FROM " + table + " c" + filter
                        + " ORDER BY c.active DESC, c.created_at DESC, c.id DESC LIMIT :limit OFFSET :offset")
                .params(params).param("limit", size).param("offset", (p - 1L) * size)
                .query((rs, n) -> new OfferRow(rs.getLong("id"), coupon ? rs.getString("code") : null,
                        coupon ? rs.getString("description") : rs.getString("name"), rs.getString("type"),
                        rs.getBigDecimal("value"), (Integer) rs.getObject("buy_quantity"),
                        (Integer) rs.getObject("get_quantity"), instant(rs, "starts_at"), instant(rs, "ends_at"),
                        status(rs, coupon), coupon ? rs.getInt("times_used") : 0,
                        coupon ? (Integer) rs.getObject("total_limit") : null, rs.getLong("paid"),
                        rs.getBigDecimal("given") == null ? null : rs.getBigDecimal("given").setScale(2),
                        rs.getBoolean("members_only"), coupon && rs.getBoolean("stackable"), rs.getLong("version")))
                .list();
        return new OfferPage(rows, p, size, total);
    }

    /** SQL for a status filter; mirrors {@link #status}. Only fixed strings, never input. */
    private static String statusSql(String status, boolean coupon) {
        String usedUp = coupon ? "(c.total_limit IS NOT NULL AND c.times_used >= c.total_limit)" : "FALSE";
        return switch (status) {
            case "PAUSED" -> "NOT c.active";
            case "ENDED" -> "c.active AND c.ends_at IS NOT NULL AND c.ends_at <= :now";
            case "SCHEDULED" -> "c.active AND c.starts_at IS NOT NULL AND c.starts_at > :now";
            case "USED_UP" -> "c.active AND NOT (c.ends_at IS NOT NULL AND c.ends_at <= :now) AND " + usedUp;
            default -> "c.active AND (c.starts_at IS NULL OR c.starts_at <= :now) AND (c.ends_at IS NULL OR c.ends_at > :now) AND NOT "
                    + usedUp;
        };
    }

    private String status(ResultSet rs, boolean coupon) throws SQLException {
        Instant now = clock.instant();
        Instant starts = instant(rs, "starts_at");
        Instant ends = instant(rs, "ends_at");
        if (!rs.getBoolean("active")) {
            return "PAUSED";
        }
        if (ends != null && !now.isBefore(ends)) {
            return "ENDED";
        }
        if (starts != null && now.isBefore(starts)) {
            return "SCHEDULED";
        }
        if (coupon && rs.getObject("total_limit") != null && rs.getInt("times_used") >= rs.getInt("total_limit")) {
            return "USED_UP";
        }
        return "LIVE";
    }

    private List<FieldErrorDto> couponErrors(CouponInput in, Long id, int timesUsed) {
        List<FieldErrorDto> errors = new ArrayList<>();
        String code = CouponService.normalise(in.code());
        if (!CODE.matcher(code).matches()) {
            errors.add(new FieldErrorDto("code", "INVALID", "Use 3 to 40 letters, digits or dashes, starting with a letter or digit."));
        } else {
            boolean taken = jdbc.sql("SELECT EXISTS (SELECT 1 FROM coupon WHERE code = :code AND id IS DISTINCT FROM :id)")
                    .param("code", code).param("id", id, java.sql.Types.BIGINT).query(Boolean.class).single();
            if (taken) {
                errors.add(new FieldErrorDto("code", "Duplicate", "Another coupon has this code."));
            }
        }
        if (in.totalLimit() != null && in.totalLimit() < timesUsed) {
            errors.add(new FieldErrorDto("totalLimit", "TOO_LOW",
                    "This coupon has already been used " + timesUsed + " times. Set the limit to at least that."));
        }
        if (in.firstOrderOnly() && in.perCustomerLimit() != null && in.perCustomerLimit() > 1) {
            errors.add(new FieldErrorDto("perCustomerLimit", "INVALID", "A first-order code can be used once per customer."));
        }
        return errors;
    }

    /** Checks the rule parts both kinds share and adds their problems to {@code errors}; throws if any. */
    private Rule check(String type, BigDecimal value, Integer buy, Integer get, Instant startsAt, Instant endsAt,
                       BigDecimal minSpend, boolean membersOnly, boolean includeReleases, boolean active,
                       List<TargetInput> targets, List<FieldErrorDto> errors) {
        BigDecimal v = value == null ? BigDecimal.ZERO : value;
        switch (type) {
            case "PERCENT", "BUY_X_GET_Y" -> {
                if (v.compareTo(BigDecimal.ONE) < 0 || v.compareTo(BigDecimal.valueOf(100)) > 0 || v.scale() > 2) {
                    errors.add(new FieldErrorDto("value", "INVALID", "Enter a percentage from 1 to 100."));
                }
            }
            case "FIXED" -> {
                if (v.compareTo(new BigDecimal("0.01")) < 0 || v.stripTrailingZeros().scale() > 2) {
                    errors.add(new FieldErrorDto("value", "INVALID", "Enter an amount of at least $0.01."));
                }
            }
            default -> v = BigDecimal.ZERO;
        }
        boolean bxgy = type.equals("BUY_X_GET_Y");
        if (bxgy && (buy == null || get == null)) {
            errors.add(new FieldErrorDto(buy == null ? "buyQuantity" : "getQuantity", "REQUIRED",
                    "Enter how many to buy and how many they get."));
        }
        if (startsAt != null && endsAt != null && !endsAt.isAfter(startsAt)) {
            errors.add(new FieldErrorDto("endsAt", "INVALID", "The end must be after the start."));
        }
        BigDecimal spend = minSpend == null ? BigDecimal.ZERO : minSpend;
        if (spend.stripTrailingZeros().scale() > 2) {
            errors.add(new FieldErrorDto("minSpend", "INVALID", "Enter an amount like 50.00."));
        }
        Set<String> seen = new HashSet<>();
        for (TargetInput t : targets) {
            if (!seen.add(t.type() + ":" + t.id())) {
                errors.add(new FieldErrorDto("targets", "DUPLICATE", "Each product, brand or category can be listed once."));
                break;
            }
        }
        if (missingTargets(targets)) {
            errors.add(new FieldErrorDto("targets", "NOT_FOUND", "One of the chosen items no longer exists."));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.", errors);
        }
        return new Rule(type, v.setScale(2, RoundingMode.HALF_UP), bxgy ? buy : null, bxgy ? get : null, startsAt, endsAt,
                spend.setScale(2, RoundingMode.HALF_UP), membersOnly, includeReleases, active, targets);
    }

    private boolean missingTargets(List<TargetInput> targets) {
        Map<String, String> tables = Map.of("PRODUCT", "product", "BRAND", "brand", "CATEGORY", "category");
        for (var entry : tables.entrySet()) {
            List<Long> ids = targets.stream().filter(t -> t.type().equals(entry.getKey())).map(TargetInput::id).distinct().toList();
            if (ids.isEmpty()) {
                continue;
            }
            long found = jdbc.sql("SELECT count(*) FROM " + entry.getValue() + " WHERE id IN (:ids)").param("ids", ids)
                    .query(Long.class).single();
            if (found != ids.size()) {
                return true;
            }
        }
        return false;
    }

    private void writeTargets(String kind, long id, List<TargetInput> targets) {
        jdbc.sql("DELETE FROM " + kind + "_target WHERE " + kind + "_id = :id").param("id", id).update();
        for (TargetInput t : targets) {
            jdbc.sql("INSERT INTO " + kind + "_target (" + kind + "_id, target_type, target_id, excluded) VALUES (:id, :type, :target, :excluded)")
                    .param("id", id).param("type", t.type()).param("target", t.id()).param("excluded", t.excluded()).update();
        }
    }

    private List<TargetView> targets(String kind, long id) {
        return jdbc.sql("""
                        SELECT t.target_type, t.target_id, t.excluded,
                               CASE t.target_type
                                   WHEN 'PRODUCT' THEN (SELECT p.name || ' (' || b.name || ')' FROM product p
                                                        JOIN brand b ON b.id = p.brand_id WHERE p.id = t.target_id)
                                   WHEN 'BRAND' THEN (SELECT name FROM brand WHERE id = t.target_id)
                                   ELSE (SELECT coalesce(parent.name || ' / ', '') || c.name FROM category c
                                         LEFT JOIN category parent ON parent.id = c.parent_id WHERE c.id = t.target_id)
                               END AS name
                        FROM %s_target t WHERE t.%s_id = :id ORDER BY t.excluded, t.target_type, t.id
                        """.formatted(kind, kind))
                .param("id", id)
                .query((rs, n) -> new TargetView(rs.getString("target_type"), rs.getLong("target_id"),
                        rs.getString("name") == null ? "Removed item" : rs.getString("name"), rs.getBoolean("excluded")))
                .list();
    }

    /** Locks the row and checks the version; returns the snapshot before the change. */
    private Map<String, Object> lock(String kind, long id, Long version) {
        Long current = jdbc.sql("SELECT version FROM " + kind + " WHERE id = :id FOR UPDATE").param("id", id)
                .query(Long.class).optional()
                .orElseThrow(() -> ApiException.notFound(kind.equals("coupon") ? "Coupon" : "Promotion"));
        if (version == null || version.longValue() != current) {
            throw new ApiException(ErrorCode.STALE_VERSION,
                    "Someone else changed this " + kind + " since you opened it. Reload and try again.");
        }
        return kind.equals("coupon") ? couponSnapshot(id) : promotionSnapshot(id);
    }

    private Map<String, Object> couponSnapshot(long id) {
        Map<String, Object> m = jdbc.sql("""
                        SELECT code, description, type, value, buy_quantity, get_quantity, starts_at, ends_at, total_limit,
                               per_customer_limit, min_spend, first_order_only, members_only, include_releases, stackable, active,
                               min_level
                        FROM coupon WHERE id = :id""")
                .param("id", id).query((rs, n) -> snapshot(rs)).single();
        m.put("targets", targetKeys("coupon", id));
        return m;
    }

    private Map<String, Object> promotionSnapshot(long id) {
        Map<String, Object> m = jdbc.sql("""
                        SELECT name, description, type, value, buy_quantity, get_quantity, starts_at, ends_at, min_spend,
                               members_only, include_releases, active, min_level, early_level, early_starts_at
                        FROM promotion WHERE id = :id""")
                .param("id", id).query((rs, n) -> snapshot(rs)).single();
        m.put("targets", targetKeys("promotion", id));
        return m;
    }

    private static Map<String, Object> snapshot(ResultSet rs) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        var meta = rs.getMetaData();
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            Object value = rs.getObject(i);
            if (value instanceof Timestamp t) {
                value = t.toInstant().toString();
            } else if (value instanceof BigDecimal b) {
                value = b.toPlainString();
            }
            m.put(meta.getColumnLabel(i), value);
        }
        return m;
    }

    private List<String> targetKeys(String kind, long id) {
        return jdbc.sql("SELECT (CASE WHEN excluded THEN '-' ELSE '+' END) || target_type || ':' || target_id FROM "
                        + kind + "_target WHERE " + kind + "_id = :id ORDER BY 1")
                .param("id", id).query(String.class).list();
    }

    private static Map<String, Object> couponParams(CouponInput in, String code, Rule rule) {
        Map<String, Object> m = ruleParams(rule);
        m.put("code", code);
        m.put("description", in.description().trim());
        m.put("total", in.totalLimit());
        m.put("perCustomer", in.perCustomerLimit());
        m.put("firstOrder", in.firstOrderOnly());
        m.put("stackable", in.stackable());
        m.put("minLevel", in.minLevel());
        return m;
    }

    private static Map<String, Object> promotionParams(PromotionInput in, Rule rule) {
        Map<String, Object> m = ruleParams(rule);
        m.put("name", in.name().trim());
        m.put("description", in.description() == null || in.description().isBlank() ? null : in.description().trim());
        m.put("minLevel", in.minLevel());
        m.put("earlyLevel", in.earlyLevel());
        m.put("earlyStarts", in.earlyStartsAt() == null ? null : Timestamp.from(in.earlyStartsAt()));
        return m;
    }

    /** Early access needs both a level and a time, before the promotion's start (D80). */
    private static List<FieldErrorDto> earlyAccessErrors(PromotionInput in) {
        List<FieldErrorDto> errors = new ArrayList<>();
        if ((in.earlyLevel() == null) != (in.earlyStartsAt() == null)) {
            errors.add(new FieldErrorDto(in.earlyLevel() == null ? "earlyLevel" : "earlyStartsAt", "REQUIRED",
                    "Choose both the level and when early access opens."));
        } else if (in.earlyStartsAt() != null && (in.startsAt() == null || !in.earlyStartsAt().isBefore(in.startsAt()))) {
            errors.add(new FieldErrorDto("earlyStartsAt", "INVALID", "Early access must open before the promotion starts."));
        }
        return errors;
    }

    private static Map<String, Object> ruleParams(Rule rule) {
        Map<String, Object> m = new HashMap<>();
        m.put("type", rule.type());
        m.put("value", rule.value());
        m.put("buy", rule.buy());
        m.put("get", rule.get());
        m.put("starts", rule.startsAt() == null ? null : Timestamp.from(rule.startsAt()));
        m.put("ends", rule.endsAt() == null ? null : Timestamp.from(rule.endsAt()));
        m.put("minSpend", rule.minSpend());
        m.put("members", rule.membersOnly());
        m.put("releases", rule.includeReleases());
        m.put("active", rule.active());
        return m;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }
}
