package com.blockandsole.customer;

import com.blockandsole.auth.AuthService;
import com.blockandsole.shared.i18n.Lang;
import com.blockandsole.shared.ratelimit.RateLimiter;
import com.blockandsole.shared.ratelimit.RateLimiter.Limit;
import java.sql.Array;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * "Download my data" (D114): everything the store holds about the signed-in person, as one JSON document. Asks for
 * the password again and allows 3 downloads an hour. Leaves out what is not theirs or would weaken security: staff
 * notes, internal support notes, password and token hashes, gift card codes. Card data is never stored here at all.
 */
@Service
public class AccountDataService {

    private static final Logger log = LoggerFactory.getLogger(AccountDataService.class);

    static final Limit EXPORT_PER_USER = new Limit("data-export", 3, Duration.ofHours(1));

    /** Columns that are internal, secret or someone else's: never part of a download. */
    private static final Set<String> HIDDEN = Set.of("id", "version", "user_id", "password_hash", "search_text",
            "unsubscribe_key", "confirm_token_hash", "code", "code_hash", "code_last4", "created_by", "updated_by",
            "moderated_by", "author_id", "assigned_to", "inspection_note", "open_reports", "demo");

    private final JdbcClient jdbc;
    private final AuthService auth;
    private final RateLimiter limiter;
    private final Clock clock;

    AccountDataService(JdbcClient jdbc, AuthService auth, RateLimiter limiter, Clock clock) {
        this.jdbc = jdbc;
        this.auth = auth;
        this.limiter = limiter;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> export(long userId, String password) {
        auth.confirmPassword(userId, password);
        limiter.acquire(EXPORT_PER_USER, Long.toString(userId), Lang.ofRequest().t(
                "You can download your data 3 times an hour. Try again later.",
                "Vous pouvez télécharger vos données 3 fois par heure. Réessayez plus tard."));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("exportedAt", clock.instant().toString());
        out.put("about", "Everything Block & Sole holds about your account. Card details are never stored by us: "
                + "payments go straight to Stripe.");
        out.put("account", one("""
                SELECT u.email, u.first_name, u.last_name, u.locale AS language, u.email_verified_at, u.created_at,
                       u.last_login_at, p.phone, p.birth_date
                  FROM app_user u LEFT JOIN customer_profile p ON p.user_id = u.id
                 WHERE u.id = :u""", userId));
        out.put("addresses", rows("SELECT * FROM user_address WHERE user_id = :u ORDER BY is_default DESC, id", userId));

        List<Map<String, Object>> orders = new ArrayList<>();
        for (Map<String, Object> order : jdbc.sql("SELECT * FROM customer_order WHERE user_id = :u ORDER BY created_at")
                .param("u", userId).query().listOfRows()) {
            Map<String, Object> view = clean(order);
            view.put("items", rows("""
                    SELECT product_name, brand_name, colourway, size_label, sku, unit_price, quantity, discount,
                           line_total
                      FROM order_item WHERE order_id = :u ORDER BY id""", ((Number) order.get("id")).longValue()));
            orders.add(view);
        }
        out.put("orders", orders);

        List<Map<String, Object>> returns = new ArrayList<>();
        for (Map<String, Object> ret : jdbc.sql("SELECT * FROM return_request WHERE user_id = :u ORDER BY created_at")
                .param("u", userId).query().listOfRows()) {
            Map<String, Object> view = clean(ret);
            view.put("items", rows("""
                    SELECT oi.product_name, oi.size_label, ri.quantity, ri.exchange_size_label, ri.condition,
                           ri.refund_amount
                      FROM return_item ri JOIN order_item oi ON oi.id = ri.order_item_id
                     WHERE ri.return_id = :u ORDER BY ri.id""", ((Number) ret.get("id")).longValue()));
            returns.add(view);
        }
        out.put("returns", returns);

        out.put("reviews", rows("""
                SELECT p.name AS product, r.rating, r.title, r.body, r.fit, r.size_label, r.status, r.hidden_reason,
                       r.helpful_count, r.created_at, r.updated_at
                  FROM product_review r JOIN product p ON p.id = r.product_id
                 WHERE r.user_id = :u ORDER BY r.created_at""", userId));
        out.put("wishlist", rows("""
                SELECT p.name AS product, c.name AS colour, v.size_label, i.created_at
                  FROM wishlist w JOIN wishlist_item i ON i.wishlist_id = w.id
                  JOIN colourway c ON c.id = i.colourway_id JOIN product p ON p.id = c.product_id
                  LEFT JOIN product_variant v ON v.id = i.variant_id
                 WHERE w.user_id = :u ORDER BY i.created_at""", userId));
        out.put("reminders", rows("""
                SELECT a.kind, p.name AS product, c.name AS colour, v.size_label, a.sent_at, a.created_at
                  FROM stock_alert a JOIN colourway c ON c.id = a.colourway_id JOIN product p ON p.id = c.product_id
                  LEFT JOIN product_variant v ON v.id = a.variant_id
                 WHERE a.user_id = :u ORDER BY a.created_at""", userId));
        out.put("drawEntries", rows("""
                SELECT p.name AS product, v.size_label, d.status, d.draw_rank, d.pay_by, d.created_at
                  FROM draw_entry d JOIN product_variant v ON v.id = d.variant_id
                  JOIN colourway c ON c.id = v.colourway_id JOIN product p ON p.id = c.product_id
                 WHERE d.user_id = :u ORDER BY d.created_at""", userId));
        out.put("giftCardPurchases", rows("""
                SELECT purchase_number, amount, buyer_name, buyer_email, recipient_name, recipient_email, message,
                       status, paid_at, created_at
                  FROM gift_card_purchase WHERE user_id = :u ORDER BY created_at""", userId));

        Map<String, Object> rewards = new LinkedHashMap<>();
        rewards.put("account", one("SELECT * FROM loyalty_account WHERE user_id = :u", userId));
        rewards.put("history", rows("""
                SELECT kind, points, balance_after, spend, ref, created_at
                  FROM loyalty_transaction WHERE user_id = :u ORDER BY created_at""", userId));
        out.put("rewards", rewards);

        List<Map<String, Object>> tickets = new ArrayList<>();
        for (Map<String, Object> ticket : jdbc.sql("SELECT * FROM support_ticket WHERE user_id = :u ORDER BY created_at")
                .param("u", userId).query().listOfRows()) {
            Map<String, Object> view = clean(ticket);
            // Internal staff notes are not part of the conversation with the customer.
            view.put("messages", rows("""
                    SELECT author_type, body, created_at FROM support_message
                     WHERE ticket_id = :u AND NOT internal ORDER BY created_at""", ((Number) ticket.get("id")).longValue()));
            tickets.add(view);
        }
        out.put("supportTickets", tickets);

        out.put("notifications", rows("""
                SELECT topic, title, body, link, read_at, created_at FROM notification
                 WHERE user_id = :u ORDER BY created_at""", userId));
        out.put("notificationSettings", rows(
                "SELECT topic, in_app, email, updated_at FROM notification_preference WHERE user_id = :u ORDER BY topic", userId));

        Map<String, Object> marketing = new LinkedHashMap<>();
        marketing.put("subscription", one("""
                SELECT email, locale AS language, confirmed_at, created_at FROM subscriber WHERE user_id = :u""", userId));
        marketing.put("topics", rows("""
                SELECT t.topic, t.source, t.subscribed_at, t.confirmed_at
                  FROM subscriber s JOIN subscriber_topic t ON t.subscriber_id = s.id
                 WHERE s.user_id = :u ORDER BY t.topic""", userId));
        marketing.put("consentHistory", rows("""
                SELECT e.email, e.topic, e.action, e.source, e.created_at
                  FROM subscriber s JOIN consent_event e ON e.subscriber_id = s.id
                 WHERE s.user_id = :u ORDER BY e.created_at""", userId));
        out.put("marketingEmail", marketing);

        log.info("Account {} downloaded its data", userId);
        return out;
    }

    private Map<String, Object> one(String sql, long userId) {
        List<Map<String, Object>> found = rows(sql, userId);
        return found.isEmpty() ? null : found.get(0);
    }

    private List<Map<String, Object>> rows(String sql, long id) {
        return jdbc.sql(sql).param("u", id).query().listOfRows().stream().map(AccountDataService::clean).toList();
    }

    /** camelCase keys, readable dates, internal columns removed. */
    private static Map<String, Object> clean(Map<String, Object> row) {
        Map<String, Object> out = new LinkedHashMap<>();
        row.forEach((column, value) -> {
            String key = column.toLowerCase(Locale.ROOT);
            if (HIDDEN.contains(key) || key.endsWith("_id") || key.endsWith("_hash") || key.contains("token")
                    || key.startsWith("stripe")) {
                return;
            }
            out.put(camel(key), plain(value));
        });
        return out;
    }

    private static Object plain(Object value) {
        if (value instanceof Timestamp ts) {
            return ts.toInstant().toString();
        }
        if (value instanceof java.sql.Date date) {
            return date.toLocalDate().toString();
        }
        if (value instanceof Array array) {
            try {
                return array.getArray();
            } catch (SQLException e) {
                return null;
            }
        }
        if (value instanceof java.math.BigDecimal || value instanceof Number || value instanceof Boolean || value == null) {
            return value;
        }
        return value.toString();
    }

    private static String camel(String column) {
        StringBuilder b = new StringBuilder();
        boolean up = false;
        for (char c : column.toCharArray()) {
            if (c == '_') {
                up = true;
            } else {
                b.append(up ? Character.toUpperCase(c) : c);
                up = false;
            }
        }
        return b.toString();
    }
}
