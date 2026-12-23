package com.blockandsole.notification;

import com.blockandsole.notification.NotificationApi.NotificationPage;
import com.blockandsole.notification.NotificationApi.NotificationView;
import com.blockandsole.notification.NotificationApi.Preference;
import com.blockandsole.notification.NotificationApi.PreferenceInput;
import com.blockandsole.shared.error.ApiException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * In-app notifications next to the service emails (D99), and each account's preferences (D100). Notifications
 * are created in the transaction of the change they report, like emails, and only when the account has them on
 * for that topic. They are kept {@link #KEEP_DAYS} days.
 */
@Service
public class InAppNotificationService {

    public enum Topic {
        ORDER, SUPPORT, RELEASE, DRAW;

        /**
         * Whether the customer may turn this topic's emails off. Order, payment, account and security emails
         * always go; ticket replies are the answer the customer asked for; draw results decide a 24-hour hold.
         * Release reminders (Notify me) are optional.
         */
        public boolean emailOptional() {
            return this == RELEASE;
        }
    }

    static final int KEEP_DAYS = 90;
    static final int MAX_TITLE = 150;
    static final int MAX_BODY = 500;

    private final JdbcClient jdbc;
    private final Clock clock;

    InAppNotificationService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Adds a notification for this account when it has in-app notifications on for the topic. Does nothing
     * for guests ({@code userId} null). {@code link} is a store path such as {@code /account/orders/BS-…}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void notify(Long userId, Topic topic, String title, String body, String link) {
        if (userId == null || !inAppOn(userId, topic)) {
            return;
        }
        jdbc.sql("""
                        INSERT INTO notification (user_id, topic, title, body, link, created_at)
                        SELECT :u, :t, :title, :body, :link, :now WHERE EXISTS (SELECT 1 FROM app_user WHERE id = :u)
                        """)
                .param("u", userId).param("t", topic.name())
                .param("title", cut(title, MAX_TITLE)).param("body", cut(body, MAX_BODY))
                .param("link", link, java.sql.Types.VARCHAR)
                .param("now", Timestamp.from(clock.instant())).update();
    }

    /** Whether an optional email of this topic may go to this account (always true for topics that can't be turned off). */
    @Transactional(readOnly = true)
    public boolean emailAllowed(long userId, Topic topic) {
        if (!topic.emailOptional()) {
            return true;
        }
        return jdbc.sql("SELECT email FROM notification_preference WHERE user_id = :u AND topic = :t")
                .param("u", userId).param("t", topic.name()).query(Boolean.class).optional().orElse(true);
    }

    private boolean inAppOn(long userId, Topic topic) {
        return jdbc.sql("SELECT in_app FROM notification_preference WHERE user_id = :u AND topic = :t")
                .param("u", userId).param("t", topic.name()).query(Boolean.class).optional().orElse(true);
    }

    // --- the account's own list --------------------------------------------------------------------

    @Transactional(readOnly = true)
    public NotificationPage list(long userId, int page, int pageSize) {
        List<NotificationView> items = jdbc.sql("""
                        SELECT id, topic, title, body, link, read_at, created_at FROM notification
                        WHERE user_id = :u AND created_at > :since ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset
                        """)
                .param("u", userId).param("since", since())
                .param("limit", pageSize).param("offset", (page - 1L) * pageSize)
                .query((rs, n) -> new NotificationView(rs.getLong("id"), rs.getString("topic"), rs.getString("title"),
                        rs.getString("body"), rs.getString("link"), rs.getTimestamp("read_at") != null,
                        rs.getTimestamp("created_at").toInstant()))
                .list();
        long total = jdbc.sql("SELECT count(*) FROM notification WHERE user_id = :u AND created_at > :since")
                .param("u", userId).param("since", since()).query(Long.class).single();
        return new NotificationPage(items, unread(userId), page, pageSize, total);
    }

    @Transactional(readOnly = true)
    public long unread(long userId) {
        return jdbc.sql("SELECT count(*) FROM notification WHERE user_id = :u AND read_at IS NULL AND created_at > :since")
                .param("u", userId).param("since", since()).query(Long.class).single();
    }

    /** Marks one of this account's notifications read; another account's id is a 404. */
    @Transactional
    public void markRead(long userId, long id) {
        int found = jdbc.sql("UPDATE notification SET read_at = COALESCE(read_at, :now) WHERE id = :id AND user_id = :u")
                .param("now", Timestamp.from(clock.instant())).param("id", id).param("u", userId).update();
        if (found == 0) {
            throw ApiException.notFound("Notification");
        }
    }

    @Transactional
    public void markAllRead(long userId) {
        jdbc.sql("UPDATE notification SET read_at = :now WHERE user_id = :u AND read_at IS NULL")
                .param("now", Timestamp.from(clock.instant())).param("u", userId).update();
    }

    // --- preferences -------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<Preference> preferences(long userId) {
        Map<Topic, boolean[]> saved = new EnumMap<>(Topic.class);
        jdbc.sql("SELECT topic, in_app, email FROM notification_preference WHERE user_id = :u").param("u", userId)
                .query((rs, n) -> saved.put(Topic.valueOf(rs.getString("topic")),
                        new boolean[] {rs.getBoolean("in_app"), rs.getBoolean("email")}))
                .list();
        List<Preference> out = new ArrayList<>();
        for (Topic t : Topic.values()) {
            boolean[] v = saved.getOrDefault(t, new boolean[] {true, true});
            out.add(new Preference(t.name(), v[0], !t.emailOptional() || v[1], t.emailOptional()));
        }
        return out;
    }

    /** Saves the given topics; emails that can't be turned off stay on whatever is sent. */
    @Transactional
    public List<Preference> update(long userId, List<PreferenceInput> input) {
        Timestamp now = Timestamp.from(clock.instant());
        for (PreferenceInput p : input) {
            Topic t = Topic.valueOf(p.topic());
            jdbc.sql("""
                            INSERT INTO notification_preference (user_id, topic, in_app, email, updated_at)
                            VALUES (:u, :t, :inApp, :email, :now)
                            ON CONFLICT (user_id, topic) DO UPDATE SET in_app = :inApp, email = :email, updated_at = :now
                            """)
                    .param("u", userId).param("t", t.name()).param("inApp", p.inApp())
                    .param("email", !t.emailOptional() || p.email()).param("now", now).update();
        }
        return preferences(userId);
    }

    // --- housekeeping -----------------------------------------------------------------------------

    /** Removes notifications older than {@link #KEEP_DAYS} days. */
    @Transactional
    public int purge() {
        return jdbc.sql("DELETE FROM notification WHERE created_at <= :since").param("since", since()).update();
    }

    private Timestamp since() {
        return Timestamp.from(clock.instant().minus(Duration.ofDays(KEEP_DAYS)));
    }

    private static String cut(String value, int max) {
        String v = value == null ? "" : value.strip();
        return v.length() <= max ? v : v.substring(0, max - 1) + "…";
    }
}
