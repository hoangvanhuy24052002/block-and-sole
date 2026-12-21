package com.blockandsole.campaign;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.campaign.CampaignContent.Footer;
import com.blockandsole.campaign.CampaignContent.Rendered;
import com.blockandsole.campaign.MarketingApi.Audience;
import com.blockandsole.campaign.MarketingApi.AudienceCount;
import com.blockandsole.campaign.MarketingApi.Block;
import com.blockandsole.campaign.MarketingApi.CampaignInput;
import com.blockandsole.campaign.MarketingApi.CampaignPage;
import com.blockandsole.campaign.MarketingApi.CampaignRow;
import com.blockandsole.campaign.MarketingApi.CampaignView;
import com.blockandsole.campaign.MarketingApi.ConsentEventView;
import com.blockandsole.campaign.MarketingApi.LinkResult;
import com.blockandsole.campaign.MarketingApi.Preview;
import com.blockandsole.campaign.MarketingApi.ProductPick;
import com.blockandsole.campaign.MarketingApi.Results;
import com.blockandsole.campaign.MarketingApi.Source;
import com.blockandsole.campaign.MarketingApi.SubscriberDetail;
import com.blockandsole.campaign.MarketingApi.SubscriberPage;
import com.blockandsole.campaign.MarketingApi.SubscriberRow;
import com.blockandsole.campaign.MarketingApi.Topic;
import com.blockandsole.notification.MailSettings;
import com.blockandsole.notification.OutboxService;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
 * Campaigns for staff with {@code campaign.manage} (D103–D107): drafts, preview, test send, scheduling, pause,
 * cancel and results. Sending itself is done by {@link CampaignSender}. Every change is audited.
 */
@Service
public class CampaignAdminService {

    private static final Logger log = LoggerFactory.getLogger(CampaignAdminService.class);
    static final List<String> STATUSES = List.of("DRAFT", "SCHEDULED", "SENDING", "PAUSED", "SENT", "CANCELLED");

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final CampaignContent content;
    private final Audiences audiences;
    private final OutboxService outbox;
    private final MailSettings mail;
    private final AuditService audit;
    private final SubscriptionService subscriptions;
    private final Clock clock;

    CampaignAdminService(JdbcClient jdbc, ObjectMapper json, CampaignContent content, Audiences audiences,
                         OutboxService outbox, MailSettings mail, AuditService audit, SubscriptionService subscriptions,
                         Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.content = content;
        this.audiences = audiences;
        this.outbox = outbox;
        this.mail = mail;
        this.audit = audit;
        this.subscriptions = subscriptions;
        this.clock = clock;
    }

    /** The audited snapshot of a campaign (no audience lists of people, only the filters). */
    record Snapshot(String name, Topic topic, String subject, String status, Instant scheduledAt, int blocks,
                    Audience audience) {
    }

    // --- reading -----------------------------------------------------------------------------------

    public CampaignPage list(String status) {
        boolean filter = status != null && STATUSES.contains(status);
        List<CampaignRow> rows = jdbc.sql("""
                        SELECT c.id, c.name, c.topic, c.subject, c.status, c.scheduled_at, c.started_at, c.finished_at,
                               c.updated_at,
                               (SELECT count(*) FROM campaign_recipient r WHERE r.campaign_id = c.id) AS recipients,
                               (SELECT count(*) FROM campaign_recipient r JOIN outbox_message m ON m.id = r.outbox_message_id
                                WHERE r.campaign_id = c.id AND m.status = 'SENT') AS sent
                        FROM campaign c
                        WHERE (:all OR c.status = :status)
                        ORDER BY CASE c.status WHEN 'SENDING' THEN 0 WHEN 'PAUSED' THEN 1 WHEN 'SCHEDULED' THEN 2
                                 WHEN 'DRAFT' THEN 3 ELSE 4 END, COALESCE(c.started_at, c.scheduled_at, c.updated_at) DESC, c.id DESC
                        LIMIT 200
                        """)
                .param("all", !filter).param("status", filter ? status : "")
                .query((rs, n) -> new CampaignRow(rs.getLong("id"), rs.getString("name"), Topic.valueOf(rs.getString("topic")),
                        rs.getString("subject"), rs.getString("status"), instant(rs, "scheduled_at"), instant(rs, "started_at"),
                        instant(rs, "finished_at"), rs.getLong("recipients"), rs.getLong("sent"), instant(rs, "updated_at")))
                .list();
        Map<String, Long> counts = new LinkedHashMap<>();
        STATUSES.forEach(s -> counts.put(s, 0L));
        jdbc.sql("SELECT status, count(*) FROM campaign GROUP BY status")
                .query((rs, n) -> counts.put(rs.getString(1), rs.getLong(2))).list();
        return new CampaignPage(rows, counts);
    }

    public CampaignView get(long id) {
        record Row(long id, String name, Topic topic, String subject, String preheader, List<Block> blocks,
                   Audience audience, String status, Instant scheduledAt, Instant startedAt, Instant finishedAt,
                   String createdBy, Instant createdAt, Instant updatedAt, long version) {
        }
        Row r = jdbc.sql("""
                        SELECT c.*, CAST(c.blocks AS text) AS blocks_json, CAST(c.audience AS text) AS audience_json,
                               trim(u.first_name || ' ' || u.last_name) AS creator
                        FROM campaign c LEFT JOIN app_user u ON u.id = c.created_by WHERE c.id = :id
                        """)
                .param("id", id)
                .query((rs, n) -> new Row(rs.getLong("id"), rs.getString("name"), Topic.valueOf(rs.getString("topic")),
                        rs.getString("subject"), rs.getString("preheader"), blocks(rs.getString("blocks_json")),
                        audience(rs.getString("audience_json")), rs.getString("status"), instant(rs, "scheduled_at"),
                        instant(rs, "started_at"), instant(rs, "finished_at"), rs.getString("creator"),
                        instant(rs, "created_at"), instant(rs, "updated_at"), rs.getLong("version")))
                .optional().orElseThrow(CampaignAdminService::notFound);
        List<LinkResult> links = jdbc.sql("SELECT path, clicks FROM campaign_link WHERE campaign_id = :id ORDER BY clicks DESC, id")
                .param("id", id).query((rs, n) -> new LinkResult(rs.getString(1), rs.getLong(2))).list();
        return new CampaignView(r.id(), r.name(), r.topic(), r.subject(), r.preheader(), r.blocks(), r.audience(),
                r.status(), r.scheduledAt(), r.startedAt(), r.finishedAt(), r.createdBy(), r.createdAt(), r.updatedAt(),
                r.version(), results(id), links, !content.sender().isEmpty());
    }

    /** Results (D105). Orders: paid, not cancelled, on the same account or address, within 7 days of the first click. */
    Results results(long id) {
        return jdbc.sql("""
                        SELECT count(*) AS recipients,
                               count(*) FILTER (WHERE r.status = 'QUEUED') AS queued,
                               count(*) FILTER (WHERE m.status = 'SENT') AS sent,
                               count(*) FILTER (WHERE m.status = 'FAILED') AS failed,
                               count(*) FILTER (WHERE r.status = 'SKIPPED') AS skipped,
                               count(*) FILTER (WHERE r.status = 'PENDING') AS waiting,
                               count(*) FILTER (WHERE r.first_click_at IS NOT NULL) AS clickers,
                               COALESCE(sum(r.clicks), 0) AS clicks,
                               (SELECT count(DISTINCT e.subscriber_id) FROM consent_event e
                                WHERE e.campaign_id = :id AND e.action = 'WITHDRAWN') AS unsubscribed
                        FROM campaign_recipient r LEFT JOIN outbox_message m ON m.id = r.outbox_message_id
                        WHERE r.campaign_id = :id
                        """)
                .param("id", id)
                .query((rs, n) -> {
                    Object[] orders = orders(id);
                    return new Results(rs.getLong("recipients"), rs.getLong("queued"), rs.getLong("sent"),
                            rs.getLong("failed"), rs.getLong("skipped"), rs.getLong("waiting"), rs.getLong("unsubscribed"),
                            rs.getLong("clickers"), rs.getLong("clicks"), (Long) orders[0], (BigDecimal) orders[1]);
                })
                .single();
    }

    private Object[] orders(long id) {
        return jdbc.sql("""
                        SELECT count(*), COALESCE(sum(o.subtotal - o.discount), 0)
                        FROM customer_order o
                        WHERE o.paid_at IS NOT NULL AND o.status <> 'CANCELLED' AND o.id IN (
                            SELECT o2.id FROM campaign_recipient r
                            JOIN subscriber s ON s.id = r.subscriber_id
                            JOIN customer_order o2 ON (o2.user_id = s.user_id
                                 OR (o2.user_id IS NULL AND s.user_id IS NULL AND lower(o2.email) = s.email))
                            WHERE r.campaign_id = :id AND r.first_click_at IS NOT NULL
                              AND o2.paid_at >= r.first_click_at AND o2.paid_at < r.first_click_at + INTERVAL '7 days')
                        """)
                .param("id", id)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getBigDecimal(2)}).single();
    }

    public AudienceCount count(Topic topic, Audience audience) {
        return new AudienceCount(audiences.count(topic, audience));
    }

    /** Renders unsaved content as it will look, with store links and a sample unsubscribe link (D104). */
    public Preview preview(CampaignInput input) {
        throwIfInvalid(content.check(input.blocks(), false));
        Rendered r = content.render(input.subject(), input.preheader(), input.blocks(), sampleFooter(input.topic()), mail::link);
        return new Preview(input.subject(), r.html(), r.text());
    }

    public List<ProductPick> products(String q) {
        String term = q == null ? "" : q.strip().toLowerCase(Locale.ROOT);
        List<Long> ids = jdbc.sql("""
                        SELECT c.id FROM colourway c JOIN product p ON p.id = c.product_id JOIN brand b ON b.id = p.brand_id
                        WHERE c.active AND p.status NOT IN ('ARCHIVED')
                          AND (:term = '' OR lower(p.name) LIKE :like OR lower(b.name) LIKE :like
                               OR lower(c.name) LIKE :like OR lower(c.style_code) LIKE :like)
                        ORDER BY p.updated_at DESC, c.position, c.id LIMIT 20
                        """)
                .param("term", term).param("like", "%" + term.replace("%", "").replace("_", "") + "%")
                .query(Long.class).list();
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, ProductPick> picks = content.products(new LinkedHashSet<>(ids));
        return ids.stream().map(picks::get).filter(java.util.Objects::nonNull).toList();
    }

    /** The named colours, in the order given; unknown ids are left out. */
    public List<ProductPick> picked(List<Long> ids) {
        Map<Long, ProductPick> picks = content.products(new LinkedHashSet<>(ids));
        return ids.stream().distinct().map(picks::get).filter(java.util.Objects::nonNull).toList();
    }

    // --- drafts ------------------------------------------------------------------------------------

    @Transactional
    public CampaignView create(CampaignInput in, long actorId) {
        throwIfInvalid(content.check(in.blocks(), false));
        Instant now = clock.instant();
        long id = jdbc.sql("""
                        INSERT INTO campaign (name, topic, subject, preheader, blocks, audience, created_by, updated_by,
                                              created_at, updated_at)
                        VALUES (:name, :topic, :subject, :pre, CAST(:blocks AS jsonb), CAST(:aud AS jsonb), :u, :u, :now, :now)
                        RETURNING id
                        """)
                .param("name", in.name().strip()).param("topic", in.topic().name()).param("subject", in.subject().strip())
                .param("pre", blankToNull(in.preheader())).param("blocks", write(in.blocks()))
                .param("aud", write(in.audience())).param("u", actorId).param("now", Timestamp.from(now))
                .query(Long.class).single();
        audit.record(actorId, new Change("campaign.create", "campaign", id, "Created campaign " + in.name().strip(), null,
                snapshot(id)));
        return get(id);
    }

    @Transactional
    public CampaignView update(long id, CampaignInput in, long actorId) {
        Snapshot before = lockEditable(id, in.version());
        throwIfInvalid(content.check(in.blocks(), false));
        jdbc.sql("""
                        UPDATE campaign SET name = :name, topic = :topic, subject = :subject, preheader = :pre,
                               blocks = CAST(:blocks AS jsonb), audience = CAST(:aud AS jsonb), updated_by = :u,
                               updated_at = :now, version = version + 1
                        WHERE id = :id
                        """)
                .param("name", in.name().strip()).param("topic", in.topic().name()).param("subject", in.subject().strip())
                .param("pre", blankToNull(in.preheader())).param("blocks", write(in.blocks()))
                .param("aud", write(in.audience())).param("u", actorId).param("now", Timestamp.from(clock.instant()))
                .param("id", id).update();
        audit.record(actorId, new Change("campaign.update", "campaign", id, "Edited campaign " + in.name().strip(), before,
                snapshot(id)));
        return get(id);
    }

    @Transactional
    public void delete(long id, long version, long actorId) {
        Snapshot before = lock(id, version);
        if (!"DRAFT".equals(before.status())) {
            throw state("Only drafts can be deleted. Cancel the campaign instead.");
        }
        jdbc.sql("DELETE FROM campaign WHERE id = :id").param("id", id).update();
        audit.record(actorId, new Change("campaign.delete", "campaign", id, "Deleted draft " + before.name(), before, null));
    }

    /** A test copy to the staff member's own address, marked [Test] (D104). Links go straight to the store. */
    @Transactional
    public String testSend(long id, long actorId) {
        CampaignView c = get(id);
        throwIfInvalid(content.check(c.blocks(), true));
        String to = jdbc.sql("SELECT email FROM app_user WHERE id = :u").param("u", actorId).query(String.class).single();
        Rendered r = content.render(c.subject(), c.preheader(), c.blocks(), sampleFooter(c.topic()), mail::link);
        outbox.enqueueMarketing(to, "[Test] " + c.subject(), r.text(), r.html(), null);
        audit.record(actorId, new Change("campaign.test", "campaign", id, "Sent a test of " + c.name() + " to themselves",
                null, null));
        return SubscriptionService.mask(to);
    }

    // --- sending states (D107) ------------------------------------------------------------------------

    /** Send now ({@code at} null or past) or schedule. Content, sender details and audience must be ready. */
    @Transactional
    public CampaignView schedule(long id, Instant at, long version, long actorId) {
        Snapshot before = lockEditable(id, version);
        CampaignView c = get(id);
        List<FieldErrorDto> errors = new ArrayList<>(content.check(c.blocks(), true));
        if (content.sender().isEmpty()) {
            errors.add(new FieldErrorDto("sender", "REQUIRED",
                    "Add the store's mailing address and support email in Settings first: every marketing email must show them."));
        }
        throwIfInvalid(errors);
        if (audiences.count(c.topic(), c.audience()) == 0) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Nobody matches this audience yet.",
                    List.of(new FieldErrorDto("audience", "EMPTY", "Nobody matches this audience yet.")));
        }
        Instant now = clock.instant();
        if (at != null && at.isAfter(now.plusSeconds(60))) {
            if (at.isAfter(now.plus(java.time.Duration.ofDays(365)))) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choose a time within a year.",
                        List.of(new FieldErrorDto("at", "RANGE", "Choose a time within a year.")));
            }
            jdbc.sql("""
                            UPDATE campaign SET status = 'SCHEDULED', scheduled_at = :at, updated_by = :u, updated_at = :now,
                                   version = version + 1 WHERE id = :id
                            """)
                    .param("at", Timestamp.from(at)).param("u", actorId).param("now", Timestamp.from(now)).param("id", id)
                    .update();
            audit.record(actorId, new Change("campaign.schedule", "campaign", id, "Scheduled campaign " + c.name(), before,
                    snapshot(id)));
        } else {
            start(id, now);
            jdbc.sql("UPDATE campaign SET updated_by = :u, version = version + 1 WHERE id = :id")
                    .param("u", actorId).param("id", id).update();
            audit.record(actorId, new Change("campaign.send", "campaign", id, "Started sending campaign " + c.name(), before,
                    snapshot(id)));
        }
        return get(id);
    }

    /** Takes a scheduled campaign back to a draft. */
    @Transactional
    public CampaignView unschedule(long id, long version, long actorId) {
        return move(id, version, actorId, Set.of("SCHEDULED"), "DRAFT", "campaign.unschedule", "Took campaign %s off the schedule");
    }

    @Transactional
    public CampaignView pause(long id, long version, long actorId) {
        return move(id, version, actorId, Set.of("SENDING"), "PAUSED", "campaign.pause", "Paused campaign %s");
    }

    @Transactional
    public CampaignView resume(long id, long version, long actorId) {
        return move(id, version, actorId, Set.of("PAUSED"), "SENDING", "campaign.resume", "Resumed campaign %s");
    }

    /** Stops a scheduled or running campaign for good: emails not yet queued are never sent. */
    @Transactional
    public CampaignView cancel(long id, long version, long actorId) {
        return move(id, version, actorId, Set.of("SCHEDULED", "SENDING", "PAUSED"), "CANCELLED", "campaign.cancel",
                "Cancelled campaign %s");
    }

    private CampaignView move(long id, long version, long actorId, Set<String> from, String to, String action, String summary) {
        Snapshot before = lock(id, version);
        if (!from.contains(before.status())) {
            throw state("This campaign is " + before.status().toLowerCase(Locale.ROOT) + " now. Reload to see its state.");
        }
        jdbc.sql("""
                        UPDATE campaign SET status = :to, updated_by = :u, updated_at = :now, version = version + 1,
                               scheduled_at = CASE WHEN :to = 'DRAFT' THEN NULL ELSE scheduled_at END,
                               finished_at = CASE WHEN :to = 'CANCELLED' THEN :now ELSE finished_at END
                        WHERE id = :id
                        """)
                .param("to", to).param("u", actorId).param("now", Timestamp.from(clock.instant())).param("id", id).update();
        audit.record(actorId, new Change(action, "campaign", id, String.format(summary, before.name()), before, snapshot(id)));
        return get(id);
    }

    /**
     * Fixes the audience and the links and starts sending (D103, D105). Called when staff send now, or by the job
     * when a scheduled time comes. The campaign row must be locked by the caller.
     */
    void start(long id, Instant now) {
        CampaignView c = get(id);
        for (String path : content.paths(c.blocks())) {
            jdbc.sql("INSERT INTO campaign_link (campaign_id, path) VALUES (:c, :p) ON CONFLICT DO NOTHING")
                    .param("c", id).param("p", path).update();
        }
        List<Long> people = audiences.subscriberIds(c.topic(), c.audience());
        for (Long subscriberId : people) {
            jdbc.sql("""
                            INSERT INTO campaign_recipient (campaign_id, subscriber_id, recipient_key)
                            VALUES (:c, :s, :k) ON CONFLICT DO NOTHING
                            """)
                    .param("c", id).param("s", subscriberId).param("k", SubscriptionService.randomKey()).update();
        }
        jdbc.sql("UPDATE campaign SET status = 'SENDING', started_at = :now, updated_at = :now WHERE id = :id")
                .param("now", Timestamp.from(now)).param("id", id).update();
        log.info("Campaign {} started for {} people", id, people.size());
    }

    // --- subscribers -----------------------------------------------------------------------------------

    /** Everyone with a consent record, including people who left every topic, so their history stays findable. */
    public SubscriberPage subscribers(String q, Topic topic, int page, int pageSize) {
        String term = q == null ? "" : q.strip().toLowerCase(Locale.ROOT);
        String where = """
                WHERE (:term = '' OR COALESCE(u.email, s.email) LIKE :like)
                  AND (:topic = '' OR EXISTS (SELECT 1 FROM subscriber_topic t WHERE t.subscriber_id = s.id AND t.topic = :topic))
                """;
        String like = "%" + term.replace("%", "").replace("_", "") + "%";
        String t = topic == null ? "" : topic.name();
        List<SubscriberRow> rows = jdbc.sql("""
                        SELECT s.id, COALESCE(u.email, s.email) AS email, s.user_id IS NOT NULL AS account, s.created_at,
                               (SELECT string_agg(topic, ',' ORDER BY topic) FROM subscriber_topic t
                                WHERE t.subscriber_id = s.id AND t.confirmed_at IS NOT NULL) AS on_topics,
                               (SELECT string_agg(topic, ',' ORDER BY topic) FROM subscriber_topic t
                                WHERE t.subscriber_id = s.id AND t.confirmed_at IS NULL) AS waiting
                        FROM subscriber s LEFT JOIN app_user u ON u.id = s.user_id
                        """ + where + " ORDER BY s.created_at DESC, s.id DESC LIMIT :limit OFFSET :offset")
                .param("term", term).param("like", like).param("topic", t)
                .param("limit", pageSize).param("offset", (page - 1) * pageSize)
                .query((rs, n) -> row(rs)).list();
        long total = jdbc.sql("SELECT count(*) FROM subscriber s LEFT JOIN app_user u ON u.id = s.user_id " + where)
                .param("term", term).param("like", like).param("topic", t).query(Long.class).single();
        Map<String, Long> counts = new LinkedHashMap<>();
        for (Topic each : Topic.values()) {
            counts.put(each.name(), audiences.count(each, Audience.everyone()));
        }
        return new SubscriberPage(rows, total, counts);
    }

    public SubscriberDetail subscriber(long id) {
        SubscriberRow row = jdbc.sql("""
                        SELECT s.id, COALESCE(u.email, s.email) AS email, s.user_id IS NOT NULL AS account, s.created_at,
                               (SELECT string_agg(topic, ',' ORDER BY topic) FROM subscriber_topic t
                                WHERE t.subscriber_id = s.id AND t.confirmed_at IS NOT NULL) AS on_topics,
                               (SELECT string_agg(topic, ',' ORDER BY topic) FROM subscriber_topic t
                                WHERE t.subscriber_id = s.id AND t.confirmed_at IS NULL) AS waiting
                        FROM subscriber s LEFT JOIN app_user u ON u.id = s.user_id WHERE s.id = :id
                        """)
                .param("id", id).query((rs, n) -> row(rs)).optional()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "No such subscriber."));
        List<ConsentEventView> history = jdbc.sql("""
                        SELECT e.topic, e.action, e.source, c.name, e.created_at FROM consent_event e
                        LEFT JOIN campaign c ON c.id = e.campaign_id
                        WHERE e.subscriber_id = :id ORDER BY e.created_at DESC, e.id DESC LIMIT 200
                        """)
                .param("id", id)
                .query((rs, n) -> new ConsentEventView(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getTimestamp(5).toInstant()))
                .list();
        return new SubscriberDetail(row, history);
    }

    /** Takes someone off every topic when they ask staff to (source ADMIN). Audited. */
    @Transactional
    public SubscriberDetail removeAll(long id, long actorId) {
        SubscriberDetail before = subscriber(id);
        for (Topic t : before.subscriber().topics()) {
            subscriptions.leave(id, t, Source.ADMIN, null);
        }
        for (Topic t : before.subscriber().waiting()) {
            subscriptions.leave(id, t, Source.ADMIN, null);
        }
        audit.record(actorId, new Change("subscriber.remove", "subscriber", id,
                "Unsubscribed " + SubscriptionService.mask(before.subscriber().email()) + " from all topics",
                before.subscriber().topics(), List.of()));
        return subscriber(id);
    }

    // --- helpers ---------------------------------------------------------------------------------------

    private Snapshot lock(long id, long version) {
        Snapshot s = jdbc.sql("""
                        SELECT name, topic, subject, status, scheduled_at, jsonb_array_length(blocks) AS blocks,
                               CAST(audience AS text) AS audience, version
                        FROM campaign WHERE id = :id FOR UPDATE
                        """)
                .param("id", id)
                .query((rs, n) -> {
                    if (rs.getLong("version") != version) {
                        throw new ApiException(ErrorCode.STALE_VERSION,
                                "Someone else changed this campaign since you opened it. Reload and try again.");
                    }
                    return snapshot(rs);
                })
                .optional().orElseThrow(CampaignAdminService::notFound);
        return s;
    }

    private Snapshot lockEditable(long id, Long version) {
        if (version == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Reload the campaign and try again.");
        }
        Snapshot s = lock(id, version);
        if (!"DRAFT".equals(s.status()) && !"SCHEDULED".equals(s.status())) {
            throw state("This campaign has started sending, so it can't be changed.");
        }
        return s;
    }

    private Snapshot snapshot(long id) {
        return jdbc.sql("""
                        SELECT name, topic, subject, status, scheduled_at, jsonb_array_length(blocks) AS blocks,
                               CAST(audience AS text) AS audience FROM campaign WHERE id = :id
                        """)
                .param("id", id).query((rs, n) -> snapshot(rs)).single();
    }

    private Snapshot snapshot(ResultSet rs) throws SQLException {
        return new Snapshot(rs.getString("name"), Topic.valueOf(rs.getString("topic")), rs.getString("subject"),
                rs.getString("status"), instant(rs, "scheduled_at"), rs.getInt("blocks"), audience(rs.getString("audience")));
    }

    private static SubscriberRow row(ResultSet rs) throws SQLException {
        return new SubscriberRow(rs.getLong("id"), rs.getString("email"), rs.getBoolean("account"),
                topics(rs.getString("on_topics")), topics(rs.getString("waiting")), rs.getTimestamp("created_at").toInstant());
    }

    private static List<Topic> topics(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        return java.util.Arrays.stream(csv.split(",")).map(Topic::valueOf).toList();
    }

    private Footer sampleFooter(Topic topic) {
        return new Footer(topic, mail.link("/account/notifications/settings"), mail.link("/account/notifications/settings"));
    }

    List<Block> blocks(String text) {
        try {
            return json.readValue(text, new TypeReference<List<Block>>() {
            });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unreadable campaign blocks", e);
        }
    }

    Audience audience(String text) {
        try {
            Audience a = json.readValue(text, Audience.class);
            return new Audience(a.provinces() == null ? List.of() : a.provinces(), a.levels() == null ? List.of() : a.levels(),
                    a.boughtWithinDays(), a.neverBought(), a.brandIds() == null ? List.of() : a.brandIds());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unreadable campaign audience", e);
        }
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void throwIfInvalid(List<FieldErrorDto> errors) {
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, errors.get(0).message(), errors);
        }
    }

    private static ApiException state(String message) {
        return new ApiException(ErrorCode.CONFLICT, message);
    }

    static ApiException notFound() {
        return new ApiException(ErrorCode.NOT_FOUND, "No such campaign.");
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }
}
