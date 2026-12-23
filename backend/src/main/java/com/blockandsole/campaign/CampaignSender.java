package com.blockandsole.campaign;

import com.blockandsole.campaign.CampaignContent.Footer;
import com.blockandsole.campaign.CampaignContent.Rendered;
import com.blockandsole.campaign.MarketingApi.Block;
import com.blockandsole.campaign.MarketingApi.CampaignView;
import com.blockandsole.campaign.MarketingApi.Topic;
import com.blockandsole.notification.MailSettings;
import com.blockandsole.notification.OutboxService;
import com.blockandsole.shared.i18n.Lang;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sends campaigns and the price-drop digest (D105–D107). Each run queues at most a batch of emails into the outbox,
 * checking consent again for every person just before queuing; marketing email waits behind service email there.
 */
@Service
public class CampaignSender {

    private static final Logger log = LoggerFactory.getLogger(CampaignSender.class);
    static final int BATCH = 300;
    static final LocalTime DIGEST_FROM = LocalTime.of(10, 0);
    /** Stands for the recipient's key in a campaign rendered once per batch; replaced for each person. */
    private static final String KEY = "RCPTKEYPLACEHOLDER";

    private final JdbcClient jdbc;
    private final CampaignAdminService campaigns;
    private final CampaignContent content;
    private final SubscriptionService subscriptions;
    private final OutboxService outbox;
    private final MailSettings mail;
    private final Clock clock;
    private final com.blockandsole.settings.SettingService settings;

    CampaignSender(JdbcClient jdbc, CampaignAdminService campaigns, CampaignContent content,
                   SubscriptionService subscriptions, OutboxService outbox, MailSettings mail, Clock clock,
                   com.blockandsole.settings.SettingService settings) {
        this.settings = settings;
        this.jdbc = jdbc;
        this.campaigns = campaigns;
        this.content = content;
        this.subscriptions = subscriptions;
        this.outbox = outbox;
        this.mail = mail;
        this.clock = clock;
    }

    /** Starts scheduled campaigns whose time has come. Safe to run twice: each row is locked and moved once. */
    @Transactional
    public int startDue() {
        Instant now = clock.instant();
        List<Long> due = jdbc.sql("""
                        SELECT id FROM campaign WHERE status = 'SCHEDULED' AND scheduled_at <= :now
                        ORDER BY scheduled_at, id FOR UPDATE SKIP LOCKED
                        """)
                .param("now", Timestamp.from(now)).query(Long.class).list();
        for (long id : due) {
            campaigns.start(id, now);
        }
        return due.size();
    }

    /** Every marketing email must show who sent it and a mailing address (CASL, D102): without them, nothing goes out. */
    private boolean senderMissing() {
        if (!content.sender().isEmpty()) {
            return false;
        }
        log.warn("Marketing email is waiting: the business address or support email is missing in Settings");
        return true;
    }

    record Pending(long id, long campaignId, Long subscriberId, String key) {
    }

    /** Queues up to {@code limit} emails of running campaigns, then marks finished campaigns sent. */
    @Transactional
    public int sendBatch(int limit) {
        Instant now = clock.instant();
        if (senderMissing()) {
            return 0;
        }
        List<Pending> batch = jdbc.sql("""
                        SELECT r.id, r.campaign_id, r.subscriber_id, r.recipient_key FROM campaign_recipient r
                        JOIN campaign c ON c.id = r.campaign_id AND c.status = 'SENDING'
                        WHERE r.status = 'PENDING'
                        ORDER BY r.campaign_id, r.id LIMIT :limit
                        FOR UPDATE OF r SKIP LOCKED
                        """)
                .param("limit", limit)
                .query((rs, n) -> new Pending(rs.getLong(1), rs.getLong(2), (Long) rs.getObject(3), rs.getString(4)))
                .list();
        Map<String, Prepared> prepared = new HashMap<>();
        int queued = 0;
        for (Pending p : batch) {
            Lang lang = p.subscriberId() == null ? Lang.EN : subscriptions.language(p.subscriberId());
            Prepared c = prepared.computeIfAbsent(p.campaignId() + ":" + lang, k -> prepare(p.campaignId(), lang));
            if (p.subscriberId() == null || !subscriptions.canSend(p.subscriberId(), c.topic())) {
                jdbc.sql("UPDATE campaign_recipient SET status = 'SKIPPED' WHERE id = :id").param("id", p.id()).update();
                continue;
            }
            String to = subscriptions.recipient(p.subscriberId());
            long message = outbox.enqueueMarketing(to, c.subject(), c.text().replace(KEY, p.key()),
                    c.html().replace(KEY, p.key()), mail.link("/api/v1/email/one-click?key=" + p.key()));
            jdbc.sql("UPDATE campaign_recipient SET status = 'QUEUED', outbox_message_id = :m, queued_at = :now WHERE id = :id")
                    .param("m", message).param("now", Timestamp.from(now)).param("id", p.id()).update();
            queued++;
        }
        int finished = jdbc.sql("""
                        UPDATE campaign c SET status = 'SENT', finished_at = :now, updated_at = :now
                        WHERE c.status = 'SENDING'
                          AND NOT EXISTS (SELECT 1 FROM campaign_recipient r WHERE r.campaign_id = c.id AND r.status = 'PENDING')
                        """)
                .param("now", Timestamp.from(now)).update();
        if (queued > 0 || finished > 0) {
            log.info("Campaign emails queued: {}; campaigns finished: {}", queued, finished);
        }
        return queued;
    }

    private record Prepared(Topic topic, String subject, String html, String text) {
    }

    /** Renders a campaign once per language, with the recipient's key left as a placeholder in every link. */
    private Prepared prepare(long campaignId, Lang lang) {
        CampaignView c = campaigns.get(campaignId);
        Map<String, Long> links = new HashMap<>();
        jdbc.sql("SELECT path, id FROM campaign_link WHERE campaign_id = :c").param("c", campaignId)
                .query((rs, n) -> links.put(rs.getString(1), rs.getLong(2))).list();
        Footer footer = new Footer(c.topic(), mail.link(lang, "/unsubscribe#key=" + KEY),
                mail.link(lang, "/unsubscribe#key=" + KEY + "&all=1"), lang);
        Rendered r = content.render(c.subject(), c.preheader(), c.blocks(), footer, path -> {
            Long id = links.get(path);
            // Click links stay language-free: the redirect adds /fr for French readers (click()).
            return id == null ? mail.link(lang, path) : mail.link("/api/v1/email/c/" + KEY + "/" + id);
        });
        return new Prepared(c.topic(), c.subject(), r.html(), r.text());
    }

    // --- clicks (D105) ----------------------------------------------------------------------------------

    /** Counts a click and returns the store path to go to; empty when the link isn't one of this campaign's. */
    @Transactional
    public java.util.Optional<String> click(String key, long linkId) {
        Instant now = clock.instant();
        java.util.Optional<String> path = jdbc.sql("""
                        SELECT l.path FROM campaign_recipient r JOIN campaign_link l ON l.campaign_id = r.campaign_id
                        WHERE r.recipient_key = :k AND l.id = :l
                        """)
                .param("k", key).param("l", linkId).query(String.class).optional();
        if (path.isPresent()) {
            Lang lang = jdbc.sql("""
                            SELECT COALESCE(u.locale, s.locale) FROM campaign_recipient r JOIN subscriber s ON s.id = r.subscriber_id
                            LEFT JOIN app_user u ON u.id = s.user_id WHERE r.recipient_key = :k
                            """)
                    .param("k", key).query(String.class).optional().map(Lang::of).orElse(Lang.EN);
            path = path.map(lang::path);
            jdbc.sql("""
                            UPDATE campaign_recipient SET clicks = clicks + 1, first_click_at = COALESCE(first_click_at, :now)
                            WHERE recipient_key = :k
                            """)
                    .param("now", Timestamp.from(now)).param("k", key).update();
            jdbc.sql("UPDATE campaign_link SET clicks = clicks + 1 WHERE id = :l").param("l", linkId).update();
        }
        return path;
    }

    // --- price-drop digest (D106) --------------------------------------------------------------------------

    private record Drop(long itemId, long colourwayId, String brand, String product, String colour, BigDecimal was,
                        BigDecimal now) {
    }

    /**
     * From 10:00 store time, emails each Price drops subscriber with a wishlist item now cheaper than when they saved
     * it (or were last told), once a day. Each item is told once per drop; its remembered price becomes the new one.
     */
    @Transactional
    public int sendDigests(int limit) {
        ZoneId zone = settings.text("store.time-zone").map(ZoneId::of).orElse(ZoneId.of("America/Toronto"));
        ZonedDateTime local = ZonedDateTime.ofInstant(clock.instant(), zone);
        if (local.toLocalTime().isBefore(DIGEST_FROM)) {
            return 0;
        }
        return digests(local.toLocalDate(), limit);
    }

    /** Wishlist items (as w) of a live product (p) that now cost less than their remembered price. */
    private static final String CHEAPER_NOW = "\n" + """
             FROM wishlist_item w JOIN wishlist l ON l.id = w.wishlist_id
             JOIN colourway c ON c.id = w.colourway_id JOIN product p ON p.id = c.product_id
             JOIN brand b ON b.id = p.brand_id
             JOIN colourway_listing cl ON cl.id = c.id
             WHERE p.status = 'ACTIVE' AND w.seen_price IS NOT NULL
               AND colourway_price_now(w.colourway_id) < w.seen_price\s""";

    /** The digests for {@code today} (store date), whatever the time, for up to {@code limit} people. */
    @Transactional
    int digests(LocalDate today, int limit) {
        record Person(long subscriberId, long userId) {
        }
        if (senderMissing()) {
            return 0;
        }
        List<Person> people = jdbc.sql("""
                        SELECT s.id, s.user_id FROM subscriber s
                        JOIN subscriber_topic st ON st.subscriber_id = s.id AND st.topic = 'PRICE_DROPS'
                        JOIN app_user u ON u.id = s.user_id
                        WHERE (s.last_digest_on IS NULL OR s.last_digest_on < :today) AND\s""" + SubscriptionService.CAN_SEND
                        + " AND EXISTS (SELECT 1" + CHEAPER_NOW + "AND l.user_id = s.user_id)" + """

                        ORDER BY s.id LIMIT :limit FOR UPDATE OF s SKIP LOCKED
                        """)
                .param("today", Date.valueOf(today)).param("limit", limit)
                .query((rs, n) -> new Person(rs.getLong(1), rs.getLong(2))).list();
        int sent = 0;
        for (Person p : people) {
            List<Drop> drops = drops(p.userId());
            if (drops.isEmpty()) {
                continue;
            }
            send(p.subscriberId(), drops);
            for (Drop d : drops) {
                jdbc.sql("UPDATE wishlist_item SET seen_price = :p WHERE id = :id")
                        .param("p", d.now()).param("id", d.itemId()).update();
            }
            jdbc.sql("UPDATE subscriber SET last_digest_on = :today WHERE id = :s")
                    .param("today", Date.valueOf(today)).param("s", p.subscriberId()).update();
            sent++;
        }
        if (sent > 0) {
            log.info("Price-drop digests queued: {}", sent);
        }
        return sent;
    }

    private List<Drop> drops(long userId) {
        List<Drop> all = jdbc.sql("""
                        SELECT w.id, w.colourway_id, b.name AS brand, p.name AS product, c.name AS colour, w.seen_price,
                               colourway_price_now(w.colourway_id) AS now_price""" + CHEAPER_NOW + """
                        AND l.user_id = :u ORDER BY w.created_at DESC, w.id DESC
                        """)
                .param("u", userId)
                .query((rs, n) -> new Drop(rs.getLong("id"), rs.getLong("colourway_id"), rs.getString("brand"),
                        rs.getString("product"), rs.getString("colour"), rs.getBigDecimal("seen_price"),
                        rs.getBigDecimal("now_price")))
                .list();
        return all;
    }

    private void send(long subscriberId, List<Drop> drops) {
        Map<Long, Drop> byColour = new LinkedHashMap<>();
        drops.forEach(d -> byColour.putIfAbsent(d.colourwayId(), d));
        Lang l = subscriptions.language(subscriberId);
        List<String> lines = new ArrayList<>();
        for (Drop d : byColour.values()) {
            lines.add(d.brand() + " " + d.product() + ", " + d.colour()
                    + l.t(": now " + l.money(d.now()) + " (was " + l.money(d.was()) + ")",
                            " : maintenant " + l.money(d.now()) + " (avant " + l.money(d.was()) + ")"));
        }
        List<Long> pictured = byColour.keySet().stream().limit(4).toList();
        List<Block> blocks = List.of(
                new Block("HEADING", l.t("Price drops on your wishlist", "Baisses de prix sur votre liste de souhaits"),
                        null, null, null, null, null),
                new Block("TEXT", String.join("\n", lines), null, null, null, null, null),
                new Block("PRODUCTS", null, null, null, null, null, pictured),
                new Block("BUTTON", null, null, null, l.t("See your wishlist", "Voir votre liste de souhaits"),
                        "/account/wishlist", null));
        String key = subscriptions.unsubscribeKey(subscriberId);
        Footer footer = new Footer(Topic.PRICE_DROPS, mail.link(l, "/unsubscribe#key=" + key + "&topic=PRICE_DROPS"),
                mail.link(l, "/unsubscribe#key=" + key + "&all=1"), l);
        String subject = byColour.size() == 1
                ? l.t("A price dropped on your wishlist", "Un prix a baissé sur votre liste de souhaits")
                : l.t("Prices dropped on your wishlist", "Des prix ont baissé sur votre liste de souhaits");
        Rendered r = content.render(subject, lines.get(0), blocks, footer, path -> mail.link(l, path));
        outbox.enqueueMarketing(subscriptions.recipient(subscriberId), subject, r.text(), r.html(),
                mail.link("/api/v1/email/one-click?key=" + key + "&topic=PRICE_DROPS"));
    }
}
