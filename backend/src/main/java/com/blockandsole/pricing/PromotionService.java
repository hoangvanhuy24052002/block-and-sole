package com.blockandsole.pricing;

import com.blockandsole.pricing.PriceCalculator.CouponRule;
import com.blockandsole.pricing.PriceCalculator.Target;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Automatic promotions running now (spec section 12): active and inside their dates. Members-only ones
 * count only for signed-in customers. They have no usage limits, so applying one never needs a lock.
 */
@Service
public class PromotionService {

    /** A level column as its rank (0 Starter to 3 Elite Collector), for SQL. */
    public static String levelRank(String column) {
        return "(CASE " + column + " WHEN 'STARTER' THEN 0 WHEN 'STREET' THEN 1 WHEN 'GOLD' THEN 2 WHEN 'ELITE' THEN 3 END)";
    }

    private final JdbcClient jdbc;
    private final Clock clock;

    PromotionService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * {@code member}: signed in. {@code rank}: the customer's rewards level (0 Starter to 3 Elite Collector), -1 for
     * none. A promotion kept for a level needs that level or higher; one with early access opens at
     * {@code early_starts_at} for its early level and up (D80).
     */
    @Transactional(readOnly = true)
    public List<CouponRule> running(boolean member, int rank) {
        Map<Long, List<Target>> targets = new HashMap<>();
        List<Object[]> rows = jdbc.sql("""
                        SELECT id, name, type, value, buy_quantity, get_quantity, min_spend, include_releases
                        FROM promotion
                        WHERE active AND (ends_at IS NULL OR ends_at > :now)
                          AND (starts_at IS NULL OR starts_at <= :now
                               OR (early_starts_at <= :now AND %s <= :rank))
                          AND (:member OR NOT members_only)
                          AND (min_level IS NULL OR %s <= :rank)
                        ORDER BY id
                        """.formatted(levelRank("early_level"), levelRank("min_level")))
                .param("now", Timestamp.from(clock.instant())).param("member", member).param("rank", rank)
                .query((rs, n) -> new Object[] {rs.getLong("id"), rs.getString("name"), rs.getString("type"),
                        rs.getBigDecimal("value"), rs.getObject("buy_quantity"), rs.getObject("get_quantity"),
                        rs.getBigDecimal("min_spend"), rs.getBoolean("include_releases")})
                .list();
        if (rows.isEmpty()) {
            return List.of();
        }
        jdbc.sql("SELECT promotion_id, target_type, target_id, excluded FROM promotion_target WHERE promotion_id IN (:ids)")
                .param("ids", rows.stream().map(r -> (Long) r[0]).toList())
                .query((rs, n) -> targets.computeIfAbsent(rs.getLong("promotion_id"), k -> new ArrayList<>())
                        .add(new Target(rs.getString("target_type"), rs.getLong("target_id"), rs.getBoolean("excluded"))))
                .list();
        List<CouponRule> rules = new ArrayList<>();
        for (Object[] r : rows) {
            long id = (Long) r[0];
            rules.add(new CouponRule(id, null, (String) r[1], (String) r[2], (java.math.BigDecimal) r[3],
                    (Integer) r[4], (Integer) r[5], (java.math.BigDecimal) r[6], (Boolean) r[7],
                    List.copyOf(targets.getOrDefault(id, List.of()))));
        }
        return rules;
    }
}
