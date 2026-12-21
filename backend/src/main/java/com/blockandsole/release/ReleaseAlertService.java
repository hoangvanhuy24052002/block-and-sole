package com.blockandsole.release;

import com.blockandsole.catalog.ImageUrls;
import com.blockandsole.notification.EmailContent;
import com.blockandsole.notification.MailSettings;
import com.blockandsole.notification.OutboxService;
import com.blockandsole.notification.InAppNotificationService;
import com.blockandsole.notification.InAppNotificationService.Topic;
import com.blockandsole.release.ReleaseApi.Alert;
import com.blockandsole.release.ReleaseApi.AlertList;
import com.blockandsole.release.ReleaseService.Release;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * "Notify me" (D82): a one-time email when a release opens for the customer, or when a sold-out size is back.
 * Signed-in customers only. Emails go through the outbox; each alert is marked sent in the same transaction.
 */
@Service
public class ReleaseAlertService {

    private static final Logger log = LoggerFactory.getLogger(ReleaseAlertService.class);
    /** Most waiting alerts one customer may have. */
    static final int MAX_ALERTS = 100;
    static final int BATCH = 200;

    private final JdbcClient jdbc;
    private final Clock clock;
    private final ImageUrls images;
    private final ReleaseService releases;
    private final OutboxService outbox;
    private final InAppNotificationService notifications;
    private final MailSettings mail;

    ReleaseAlertService(JdbcClient jdbc, Clock clock, ImageUrls images, ReleaseService releases, OutboxService outbox,
                        MailSettings mail, InAppNotificationService notifications) {
        this.notifications = notifications;
        this.jdbc = jdbc;
        this.clock = clock;
        this.images = images;
        this.releases = releases;
        this.outbox = outbox;
        this.mail = mail;
    }

    // --- the customer's alerts --------------------------------------------------------------------

    /** A reminder for a release that is not on sale for everyone yet (scheduled or delayed). */
    @Transactional
    public void remindRelease(long userId, String styleCode) {
        long colourwayId = visibleColourway(styleCode);
        Release r = releases.forColourways(List.of(colourwayId)).get(colourwayId);
        if (r == null || "CANCELLED".equals(r.state())
                || ("SCHEDULED".equals(r.state()) && !clock.instant().isBefore(r.releaseAt()))) {
            throw new ApiException(ErrorCode.CONFLICT, "This colour isn't an upcoming release.");
        }
        checkRoom(userId);
        jdbc.sql("""
                        INSERT INTO stock_alert (user_id, kind, colourway_id) VALUES (:u, 'RELEASE', :c)
                        ON CONFLICT (user_id, colourway_id) WHERE kind = 'RELEASE'
                        DO UPDATE SET sent_at = NULL, created_at = now()
                        """)
                .param("u", userId).param("c", colourwayId).update();
    }

    @Transactional
    public void forgetRelease(long userId, String styleCode) {
        jdbc.sql("""
                        DELETE FROM stock_alert a USING colourway c
                        WHERE a.colourway_id = c.id AND c.style_code = :s AND a.user_id = :u AND a.kind = 'RELEASE'
                        """)
                .param("s", styleCode).param("u", userId).update();
    }

    /** An email when a sold-out size of a live product is back in stock online. */
    @Transactional
    public void remindRestock(long userId, String sku) {
        record Size(long variantId, long colourwayId, int available) {
        }
        Size size = jdbc.sql("""
                        SELECT v.id, v.colourway_id, COALESCE(a.available, 0) AS available FROM product_variant v
                        JOIN colourway_listing cw ON cw.id = v.colourway_id
                        JOIN product p ON p.id = cw.product_id AND p.status IN ('ACTIVE', 'COMING_SOON')
                        LEFT JOIN variant_online_availability a ON a.variant_id = v.id
                        WHERE v.sku = :sku AND v.active
                        """)
                .param("sku", sku)
                .query((rs, n) -> new Size(rs.getLong(1), rs.getLong(2), rs.getInt(3)))
                .optional().orElseThrow(() -> ApiException.notFound("Size"));
        if (size.available() > 0) {
            throw new ApiException(ErrorCode.CONFLICT, "This size is in stock.");
        }
        checkRoom(userId);
        jdbc.sql("""
                        INSERT INTO stock_alert (user_id, kind, colourway_id, variant_id) VALUES (:u, 'RESTOCK', :c, :v)
                        ON CONFLICT (user_id, variant_id) WHERE kind = 'RESTOCK'
                        DO UPDATE SET sent_at = NULL, created_at = now()
                        """)
                .param("u", userId).param("c", size.colourwayId()).param("v", size.variantId()).update();
    }

    @Transactional
    public void forgetRestock(long userId, String sku) {
        jdbc.sql("""
                        DELETE FROM stock_alert a USING product_variant v
                        WHERE a.variant_id = v.id AND v.sku = :sku AND a.user_id = :u AND a.kind = 'RESTOCK'
                        """)
                .param("sku", sku).param("u", userId).update();
    }

    @Transactional
    public void forget(long userId, long alertId) {
        int n = jdbc.sql("DELETE FROM stock_alert WHERE id = :id AND user_id = :u").param("id", alertId)
                .param("u", userId).update();
        if (n == 0) {
            throw ApiException.notFound("Reminder");
        }
    }

    /** The reminders a customer is still waiting on, newest first. */
    @Transactional(readOnly = true)
    public AlertList list(long userId) {
        int early = releases.earlyMinutesSetting();
        List<Alert> items = jdbc.sql("""
                        SELECT a.id, a.kind, a.created_at, p.slug, p.name, b.name AS brand_name, c.name AS colourway_name,
                               c.style_code, v.sku, v.size_label, cw.available, r.id AS rid, r.colourway_id, r.release_at,
                               r.state, r.purchase_limit, r.members_only, r.early_minutes, r.note, r.method, r.entry_opens_at, r.drawn_at, r.draw_closed_at, %s
                        FROM stock_alert a
                        JOIN colourway c ON c.id = a.colourway_id
                        JOIN product p ON p.id = c.product_id
                        JOIN brand b ON b.id = p.brand_id
                        LEFT JOIN colourway_listing cw ON cw.id = c.id
                        LEFT JOIN product_image i ON i.id = cw.primary_image_id
                        LEFT JOIN product_variant v ON v.id = a.variant_id
                        LEFT JOIN product_release r ON r.colourway_id = c.id
                        WHERE a.user_id = :u AND a.sent_at IS NULL
                        ORDER BY a.created_at DESC, a.id DESC
                        LIMIT :max
                        """.formatted(ImageUrls.columns("i", "img")))
                .param("u", userId).param("max", MAX_ALERTS)
                .query((rs, n) -> {
                    boolean visible = rs.getObject("available") != null;
                    Release r = rs.getObject("rid") == null ? null : new Release(rs.getLong("rid"),
                            rs.getLong("colourway_id"), rs.getTimestamp("release_at").toInstant(), rs.getString("state"),
                            rs.getInt("purchase_limit"), rs.getBoolean("members_only"),
                            rs.getObject("early_minutes") == null ? early : rs.getInt("early_minutes"), rs.getString("note"),
                            rs.getString("method"), ReleaseService.instant(rs, "entry_opens_at"), ReleaseService.instant(rs, "drawn_at"),
                            ReleaseService.instant(rs, "draw_closed_at"));
                    return new Alert(rs.getLong("id"), rs.getString("kind"), visible ? rs.getString("slug") : null,
                            rs.getString("name"), rs.getString("brand_name"), rs.getString("colourway_name"),
                            rs.getString("style_code"), rs.getString("sku"), rs.getString("size_label"),
                            visible ? images.read(rs, "img") : null, r == null ? null : r.releaseAt(),
                            r == null ? null : releases.status(r, visible ? rs.getInt("available") : 0).name(),
                            rs.getTimestamp("created_at").toInstant());
                })
                .list();
        return new AlertList(items);
    }

    private long visibleColourway(String styleCode) {
        return jdbc.sql("""
                        SELECT cw.id FROM colourway_listing cw
                        JOIN product p ON p.id = cw.product_id AND p.status IN ('ACTIVE', 'COMING_SOON')
                        WHERE cw.style_code = :s
                        """)
                .param("s", styleCode).query(Long.class).optional()
                .orElseThrow(() -> ApiException.notFound("Product"));
    }

    private void checkRoom(long userId) {
        int waiting = jdbc.sql("SELECT count(*) FROM stock_alert WHERE user_id = :u AND sent_at IS NULL")
                .param("u", userId).query(Integer.class).single();
        if (waiting >= MAX_ALERTS) {
            throw new ApiException(ErrorCode.LIMIT_REACHED,
                    "You have " + MAX_ALERTS + " reminders. Remove one in your account to add another.");
        }
    }

    // --- sending ----------------------------------------------------------------------------------

    private record Waiting(long alertId, long userId, String email, String firstName, String slug, String productName,
                           String brand, String colourway, String styleCode, String size) {
    }

    /**
     * Release reminders whose release is now open for the customer (Elite Collectors at their early time),
     * then restock alerts whose size is back. Safe to run on several instances: rows are claimed with
     * {@code FOR UPDATE SKIP LOCKED}. Returns how many emails were queued.
     */
    @Transactional
    public int sendDue() {
        int sent = 0;
        Instant now = clock.instant();
        int early = releases.earlyMinutesSetting();
        // Candidates: open for Elite Collectors at least; each customer's own time is checked below.
        List<Map.Entry<Waiting, Release>> due = jdbc.sql("""
                        SELECT a.id AS alert_id, a.user_id, u.email, u.first_name, p.slug, p.name, b.name AS brand_name,
                               c.name AS colourway_name, c.style_code, r.id, r.colourway_id, r.release_at, r.state,
                               r.purchase_limit, r.members_only, r.early_minutes, r.note, r.method, r.entry_opens_at, r.drawn_at, r.draw_closed_at
                        FROM stock_alert a
                        JOIN app_user u ON u.id = a.user_id AND u.status = 'ACTIVE'
                        JOIN product_release r ON r.colourway_id = a.colourway_id AND r.state = 'SCHEDULED'
                        JOIN colourway c ON c.id = a.colourway_id
                        JOIN product p ON p.id = c.product_id AND p.status IN ('ACTIVE', 'COMING_SOON')
                        JOIN brand b ON b.id = p.brand_id
                        WHERE a.kind = 'RELEASE' AND a.sent_at IS NULL
                          AND CASE WHEN r.method = 'DRAW' THEN r.entry_opens_at <= :now
                                   ELSE r.release_at - make_interval(mins => COALESCE(r.early_minutes, :early)) <= :now END
                        ORDER BY a.id
                        LIMIT :batch
                        FOR UPDATE OF a SKIP LOCKED
                        """)
                .param("early", early).param("now", Timestamp.from(now)).param("batch", BATCH)
                .query((rs, n) -> Map.entry(new Waiting(rs.getLong("alert_id"), rs.getLong("user_id"), rs.getString("email"),
                        rs.getString("first_name"), rs.getString("slug"), rs.getString("name"), rs.getString("brand_name"),
                        rs.getString("colourway_name"), rs.getString("style_code"), null), ReleaseService.release(rs, early)))
                .list();
        for (var e : due) {
            Waiting w = e.getKey();
            Release r = e.getValue();
            if (r.draw()) {
                // A draw: the reminder goes out when entries open (D90), once.
                if (now.isBefore(r.releaseAt())) {
                    remind(w, drawOpen(w, r));
                }
                markSent(w.alertId());
                sent++;
                continue;
            }
            boolean early_ = now.isBefore(r.releaseAt());
            if (early_ && !releases.buyer(w.userId()).elite()) {
                continue; // not this customer's time yet
            }
            remind(w, releaseOpen(w, r, early_));
            markSent(w.alertId());
            sent++;
        }
        List<Waiting> back = jdbc.sql("""
                        SELECT a.id AS alert_id, a.user_id, u.email, u.first_name, p.slug, p.name, b.name AS brand_name,
                               c.name AS colourway_name, c.style_code, v.size_label
                        FROM stock_alert a
                        JOIN app_user u ON u.id = a.user_id AND u.status = 'ACTIVE'
                        JOIN product_variant v ON v.id = a.variant_id AND v.active
                        JOIN colourway_listing c ON c.id = a.colourway_id
                        JOIN product p ON p.id = c.product_id AND p.status = 'ACTIVE'
                        JOIN brand b ON b.id = p.brand_id
                        JOIN variant_online_availability va ON va.variant_id = v.id AND va.available > 0
                        WHERE a.kind = 'RESTOCK' AND a.sent_at IS NULL
                          AND NOT EXISTS (SELECT 1 FROM product_release r WHERE r.colourway_id = c.id
                                            AND r.method = 'DRAW' AND r.draw_closed_at IS NULL AND r.state <> 'CANCELLED')
                        ORDER BY a.id
                        LIMIT :batch
                        FOR UPDATE OF a SKIP LOCKED
                        """)
                .param("batch", BATCH)
                .query((rs, n) -> new Waiting(rs.getLong("alert_id"), rs.getLong("user_id"), rs.getString("email"),
                        rs.getString("first_name"), rs.getString("slug"), rs.getString("name"), rs.getString("brand_name"),
                        rs.getString("colourway_name"), rs.getString("style_code"), rs.getString("size_label")))
                .list();
        for (Waiting w : back) {
            remind(w, restocked(w));
            markSent(w.alertId());
            sent++;
        }
        if (sent > 0) {
            log.info("Queued {} release or restock email(s)", sent);
        }
        return sent;
    }

    private void markSent(long alertId) {
        jdbc.sql("UPDATE stock_alert SET sent_at = :now WHERE id = :id")
                .param("now", Timestamp.from(clock.instant())).param("id", alertId).update();
    }

    /**
     * Tells customers waiting on a release that it moved, was delayed or was cancelled. Runs in the staff
     * change's transaction. A cancelled release closes their reminders; the others stay waiting.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int releaseChanged(long releaseId, String change) {
        int early = releases.earlyMinutesSetting();
        List<Map.Entry<Waiting, Release>> waiting = jdbc.sql("""
                        SELECT a.id AS alert_id, a.user_id, u.email, u.first_name, p.slug, p.name, b.name AS brand_name,
                               c.name AS colourway_name, c.style_code, r.id, r.colourway_id, r.release_at, r.state,
                               r.purchase_limit, r.members_only, r.early_minutes, r.note, r.method, r.entry_opens_at, r.drawn_at, r.draw_closed_at
                        FROM product_release r
                        JOIN stock_alert a ON a.colourway_id = r.colourway_id AND a.kind = 'RELEASE' AND a.sent_at IS NULL
                        JOIN app_user u ON u.id = a.user_id AND u.status = 'ACTIVE'
                        JOIN colourway c ON c.id = r.colourway_id
                        JOIN product p ON p.id = c.product_id
                        JOIN brand b ON b.id = p.brand_id
                        WHERE r.id = :r
                        ORDER BY a.id
                        """)
                .param("r", releaseId)
                .query((rs, n) -> Map.entry(new Waiting(rs.getLong("alert_id"), rs.getLong("user_id"), rs.getString("email"),
                        rs.getString("first_name"), rs.getString("slug"), rs.getString("name"), rs.getString("brand_name"),
                        rs.getString("colourway_name"), rs.getString("style_code"), null), ReleaseService.release(rs, early)))
                .list();
        for (var e : waiting) {
            remind(e.getKey(), changed(e.getKey(), e.getValue(), change));
            if ("CANCELLED".equals(change)) {
                markSent(e.getKey().alertId());
            }
        }
        return waiting.size();
    }

    // --- emails -------------------------------------------------------------------------------------

    /**
     * A reminder the customer asked for: the email unless they turned release emails off, and the in-app copy
     * unless they turned those off (D100). Either way the reminder counts as sent.
     */
    private void remind(Waiting w, EmailContent email) {
        if (notifications.emailAllowed(w.userId(), Topic.RELEASE)) {
            outbox.enqueueEmail(w.email(), email);
        }
        notifications.notify(w.userId(), Topic.RELEASE, email.subject(),
                email.paragraphs().isEmpty() ? title(w) : email.paragraphs().get(0),
                "/products/" + w.slug() + "?colour=" + w.styleCode());
    }

    private String link(Waiting w) {
        return mail.link("/products/" + w.slug() + "?colour=" + w.styleCode());
    }

    private static String title(Waiting w) {
        return w.brand() + " " + w.productName() + " (" + w.colourway() + ")";
    }

    private EmailContent releaseOpen(Waiting w, Release r, boolean early) {
        List<String> lines = new ArrayList<>();
        if (early) {
            lines.add("Your Elite Collector early access is open: you can buy the " + title(w)
                    + " now, before it opens to everyone " + releases.when(r.releaseAt()) + ".");
        } else {
            lines.add("The " + title(w) + " is out now.");
        }
        lines.add("Limit " + (r.purchaseLimit() == 1 ? "1 pair" : r.purchaseLimit() + " pairs") + " per customer."
                + (r.membersOnly() ? " Sign in with your Block & Sole account to buy it." : ""));
        lines.add("Sizes go fast, and nothing is held for you until you check out.");
        return new EmailContent(early ? "Early access: " + w.brand() + " " + w.productName()
                        : "Out now: " + w.brand() + " " + w.productName(), "Hi " + w.firstName() + ",", lines,
                "Shop the release", link(w), "You asked us to tell you about this release. This is a one-time reminder.");
    }

    private EmailContent drawOpen(Waiting w, Release r) {
        return new EmailContent("Draw open: " + w.brand() + " " + w.productName(), "Hi " + w.firstName() + ",",
                List.of("Entries are open for the " + title(w) + " draw. Choose your size and enter on the product page.",
                        "Entries close and the draw runs " + releases.when(r.releaseAt())
                                + ". Every entry for a size has the same chance, and winners have 24 hours to pay."),
                "Enter the draw", link(w), "Draw rules: " + mail.link("/help/draws")
                        + ". You asked us to tell you about this release. This is a one-time reminder.");
    }

    private EmailContent restocked(Waiting w) {
        return new EmailContent("Back in stock: " + w.brand() + " " + w.productName(), "Hi " + w.firstName() + ",",
                List.of("Size " + w.size() + " of the " + title(w) + " is back in stock.",
                        "Sizes go fast, and nothing is held for you until you check out."),
                "Shop now", link(w),
                "You asked us to tell you when this size was back. This is a one-time email.");
    }

    private EmailContent changed(Waiting w, Release r, String change) {
        String note = r.note() == null || r.note().isBlank() ? null : r.note();
        List<String> lines = new ArrayList<>();
        String subject;
        switch (change) {
            case "CANCELLED" -> {
                subject = "Release cancelled: " + w.brand() + " " + w.productName();
                lines.add("The " + title(w) + " release has been cancelled. We're sorry.");
            }
            case "DELAYED" -> {
                subject = "Release delayed: " + w.brand() + " " + w.productName();
                lines.add("The " + title(w) + " release has been delayed. We'll email you the new date.");
            }
            default -> {
                subject = "New release date: " + w.brand() + " " + w.productName();
                lines.add("The " + title(w) + " now releases " + releases.when(r.releaseAt()) + ".");
                lines.add("Your reminder is still on: we'll email you when it opens.");
            }
        }
        if (note != null) {
            lines.add(note);
        }
        return new EmailContent(subject, "Hi " + w.firstName() + ",", lines, "See the release", link(w),
                "You asked us to tell you about this release.");
    }
}
