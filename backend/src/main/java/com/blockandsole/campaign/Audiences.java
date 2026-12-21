package com.blockandsole.campaign;

import com.blockandsole.campaign.MarketingApi.Audience;
import com.blockandsole.campaign.MarketingApi.Topic;
import com.blockandsole.rewards.RewardsService;
import com.blockandsole.rewards.RewardsService.Level;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Who a campaign reaches (D103): confirmed subscribers of its topic who may be emailed now, narrowed by province,
 * rewards level, recent or no purchases and brands bought. A person's orders are their account's orders, or for a
 * sign-up without an account the guest orders placed with that address; only paid orders that were not cancelled count.
 */
@Component
class Audiences {

    private static final ZoneId STORE_ZONE = ZoneId.of("America/Toronto");

    /** The paid orders of the person in row s/u. */
    private static final String THEIR_ORDERS = """
            o.paid_at IS NOT NULL AND o.status <> 'CANCELLED'
            AND (o.user_id = s.user_id OR (o.user_id IS NULL AND s.user_id IS NULL AND lower(o.email) = s.email))""";

    private final JdbcClient jdbc;
    private final RewardsService rewards;
    private final Clock clock;

    Audiences(JdbcClient jdbc, RewardsService rewards, Clock clock) {
        this.jdbc = jdbc;
        this.rewards = rewards;
        this.clock = clock;
    }

    long count(Topic topic, Audience audience) {
        return query("SELECT count(*)", topic, audience).query(Long.class).single();
    }

    List<Long> subscriberIds(Topic topic, Audience audience) {
        return query("SELECT s.id", topic, audience, " ORDER BY s.id").query(Long.class).list();
    }

    private JdbcClient.StatementSpec query(String select, Topic topic, Audience a) {
        return query(select, topic, a, "");
    }

    private JdbcClient.StatementSpec query(String select, Topic topic, Audience a, String order) {
        StringBuilder sql = new StringBuilder(select).append("""
                 FROM subscriber s
                JOIN subscriber_topic st ON st.subscriber_id = s.id AND st.topic = :topic
                LEFT JOIN app_user u ON u.id = s.user_id
                WHERE\s""").append(SubscriptionService.CAN_SEND);
        boolean provinces = a.provinces() != null && !a.provinces().isEmpty();
        boolean levels = a.levels() != null && !a.levels().isEmpty();
        boolean brands = a.brandIds() != null && !a.brandIds().isEmpty();
        if (provinces) {
            sql.append("""

                    AND COALESCE(
                        (SELECT ad.province FROM user_address ad WHERE ad.user_id = s.user_id AND ad.is_default LIMIT 1),
                        (SELECT o.ship_province FROM customer_order o WHERE\s""").append(THEIR_ORDERS).append("""
                         AND o.ship_province IS NOT NULL ORDER BY o.paid_at DESC LIMIT 1)) IN (:provinces)""");
        }
        if (levels) {
            // Same spend as RewardsService.spend: points-earning orders posted in the last 12 months, less reversals.
            sql.append("""

                    AND s.user_id IS NOT NULL AND (CASE
                        WHEN spend.v >= :elite THEN 'ELITE' WHEN spend.v >= :gold THEN 'GOLD'
                        WHEN spend.v >= :street THEN 'STREET' ELSE 'STARTER' END) IN (:levels)""");
        }
        if (a.boughtWithinDays() != null) {
            sql.append("\nAND EXISTS (SELECT 1 FROM customer_order o WHERE ").append(THEIR_ORDERS)
                    .append(" AND o.paid_at >= :boughtSince)");
        }
        if (a.neverBought()) {
            sql.append("\nAND NOT EXISTS (SELECT 1 FROM customer_order o WHERE ").append(THEIR_ORDERS).append(")");
        }
        if (brands) {
            sql.append("\nAND EXISTS (SELECT 1 FROM customer_order o JOIN order_item oi ON oi.order_id = o.id WHERE ")
                    .append(THEIR_ORDERS)
                    .append(" AND oi.brand_name IN (SELECT b.name FROM brand b WHERE b.id IN (:brands)))");
        }
        String body = sql.toString();
        if (levels) {
            body = body.replace("LEFT JOIN app_user u ON u.id = s.user_id", """
                    LEFT JOIN app_user u ON u.id = s.user_id
                    CROSS JOIN LATERAL (
                        SELECT GREATEST(COALESCE(SUM(t.spend), 0), 0) AS v FROM loyalty_transaction t
                        JOIN loyalty_transaction e ON e.order_id = t.order_id AND e.kind = 'EARN'
                        WHERE t.user_id = s.user_id AND t.kind IN ('EARN', 'EARN_REVERSAL') AND e.created_at > :yearAgo) spend""");
        }
        JdbcClient.StatementSpec spec = jdbc.sql(body + order).param("topic", topic.name());
        if (provinces) {
            spec = spec.param("provinces", a.provinces());
        }
        if (levels) {
            var program = rewards.program();
            spec = spec.param("levels", a.levels())
                    .param("street", program.spend().get(Level.STREET))
                    .param("gold", program.spend().get(Level.GOLD))
                    .param("elite", program.spend().get(Level.ELITE))
                    .param("yearAgo", Timestamp.from(ZonedDateTime.ofInstant(clock.instant(), STORE_ZONE).minusMonths(12).toInstant()));
        }
        if (a.boughtWithinDays() != null) {
            spec = spec.param("boughtSince", Timestamp.from(clock.instant().minus(Duration.ofDays(a.boughtWithinDays()))));
        }
        if (brands) {
            spec = spec.param("brands", a.brandIds());
        }
        return spec;
    }
}
