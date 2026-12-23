package com.blockandsole.campaign;

import com.blockandsole.campaign.MarketingApi.Confirmed;
import com.blockandsole.campaign.MarketingApi.Preferences;
import com.blockandsole.campaign.MarketingApi.Source;
import com.blockandsole.campaign.MarketingApi.Topic;
import com.blockandsole.campaign.MarketingApi.TopicState;
import com.blockandsole.campaign.MarketingApi.UnsubscribeView;
import com.blockandsole.notification.EmailContent;
import com.blockandsole.notification.MailSettings;
import com.blockandsole.notification.OutboxService;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.i18n.Lang;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Marketing consent (D101, D102). Footer and guest sign-ups wait for an emailed confirmation link; a signed-in
 * customer's choice counts at once, but nothing is sent to an account until its email is verified. Every grant,
 * confirmation and withdrawal is written to the append-only {@code consent_event}.
 */
@Service
public class SubscriptionService {

    private static final Logger log = LoggerFactory.getLogger(SubscriptionService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    static final Duration CONFIRM_TTL = Duration.ofDays(7);

    /**
     * Confirmed subscribers of a topic that may be emailed now (D101): the topic is confirmed and, for an account,
     * the account is active with a verified email. Columns: s (subscriber), st (topic), u (account or null).
     */
    static final String CAN_SEND = """
            st.confirmed_at IS NOT NULL
            AND (s.user_id IS NULL OR (u.email_verified_at IS NOT NULL AND u.status = 'ACTIVE'))""";

    private final JdbcClient jdbc;
    private final OutboxService outbox;
    private final MailSettings mail;
    private final Clock clock;

    SubscriptionService(JdbcClient jdbc, OutboxService outbox, MailSettings mail, Clock clock) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.mail = mail;
        this.clock = clock;
    }

    // --- footer and guest checkout ----------------------------------------------------------------

    /**
     * A sign-up that has to be confirmed by email: the footer form, or the box at a guest checkout. The answer is the
     * same whatever the address's state; a confirmation email goes out unless the topic is already confirmed.
     */
    @Transactional
    public void signUp(String email, Topic topic, Source source) {
        String address = email.strip().toLowerCase(Locale.ROOT);
        long id = forEmail(address);
        Optional<Instant> confirmed = topicConfirmedAt(id, topic);
        if (confirmed.isPresent()) {
            return;
        }
        Instant now = clock.instant();
        int added = jdbc.sql("""
                        INSERT INTO subscriber_topic (subscriber_id, topic, source, subscribed_at)
                        VALUES (:s, :t, :src, :now) ON CONFLICT DO NOTHING
                        """)
                .param("s", id).param("t", topic.name()).param("src", source.name()).param("now", Timestamp.from(now))
                .update();
        if (added > 0) {
            event(id, topic, "GRANTED", source, null);
        }
        String token = randomKey();
        jdbc.sql("""
                        UPDATE subscriber SET confirm_token_hash = :h, confirm_expires_at = :exp, updated_at = :now
                        WHERE id = :s
                        """)
                .param("h", sha256(token)).param("exp", Timestamp.from(now.plus(CONFIRM_TTL)))
                .param("now", Timestamp.from(now)).param("s", id).update();
        Lang l = language(id);
        String what = topic.label(l).toLowerCase(l.locale());
        outbox.enqueueEmail(recipient(id), new EmailContent(
                l.t("Confirm your Block & Sole emails", "Confirmez vos courriels Block & Sole"), l.t("Hi,", "Bonjour,"),
                List.of(l.t("Someone, hopefully you, asked to get " + what + " from Block & Sole at this address.",
                                "Quelqu’un, vous sans doute, a demandé de recevoir les « " + what
                                        + " » de Block & Sole à cette adresse."),
                        l.t("Confirm below and we'll start sending. You can leave with one click in any email.",
                                "Confirmez ci-dessous et nous commencerons l’envoi. Vous pouvez vous désabonner en un clic dans chaque courriel.")),
                l.t("Confirm my subscription", "Confirmer mon abonnement"), mail.link(l, "/newsletter/confirm#token=" + token),
                l.t("The link works for 7 days. If you didn't ask for this, ignore this email: we won't write again.",
                        "Le lien est valide 7 jours. Si vous n’avez rien demandé, ignorez ce courriel : nous ne vous écrirons plus."),
                l));
        log.info("Subscriber {} asked for {} from {}", id, topic, source);
    }

    /** The emailed link: confirms the address and every topic waiting on it. */
    @Transactional
    public Confirmed confirm(String token) {
        Instant now = clock.instant();
        Long id = jdbc.sql("""
                        SELECT id FROM subscriber WHERE confirm_token_hash = :h AND confirm_expires_at > :now FOR UPDATE
                        """)
                .param("h", sha256(token.strip())).param("now", Timestamp.from(now))
                .query(Long.class).optional()
                .orElseThrow(() -> new ApiException(ErrorCode.TOKEN_INVALID,
                        "This link has expired or was already used. Sign up again to get a new one."));
        jdbc.sql("""
                        UPDATE subscriber SET confirm_token_hash = NULL, confirm_expires_at = NULL,
                               confirmed_at = COALESCE(confirmed_at, :now), updated_at = :now
                        WHERE id = :s
                        """)
                .param("now", Timestamp.from(now)).param("s", id).update();
        jdbc.sql("UPDATE subscriber_topic SET confirmed_at = :now WHERE subscriber_id = :s AND confirmed_at IS NULL")
                .param("now", Timestamp.from(now)).param("s", id).update();
        event(id, null, "CONFIRMED", Source.EMAIL_LINK, null);
        log.info("Subscriber {} confirmed", id);
        return new Confirmed(topics(id).entrySet().stream().filter(e -> e.getValue() != null).map(Map.Entry::getKey)
                .sorted().toList());
    }

    // --- accounts -----------------------------------------------------------------------------------

    /** A signed-in customer opts in (account page, registration or checkout box): counts at once (D101). */
    @Transactional
    public void optIn(long userId, Set<Topic> topics, Source source) {
        if (topics.isEmpty()) {
            return;
        }
        long id = forAccount(userId);
        Instant now = clock.instant();
        for (Topic topic : topics) {
            int changed = jdbc.sql("""
                            INSERT INTO subscriber_topic (subscriber_id, topic, source, subscribed_at, confirmed_at)
                            VALUES (:s, :t, :src, :now, :now)
                            ON CONFLICT (subscriber_id, topic) DO UPDATE SET confirmed_at = :now, source = :src
                            WHERE subscriber_topic.confirmed_at IS NULL
                            """)
                    .param("s", id).param("t", topic.name()).param("src", source.name())
                    .param("now", Timestamp.from(now)).update();
            if (changed > 0) {
                event(id, topic, "GRANTED", source, null);
            }
        }
        log.info("Account {} opted in to {} from {}", userId, topics, source);
    }

    public Preferences preferences(long userId) {
        record Account(String email, boolean verified) {
        }
        Account account = jdbc.sql("SELECT email, email_verified_at IS NOT NULL AS v FROM app_user WHERE id = :u")
                .param("u", userId).query((rs, n) -> new Account(rs.getString(1), rs.getBoolean(2))).single();
        Map<Topic, Instant> state = accountSubscriber(userId).map(this::topics).orElse(Map.of());
        List<TopicState> list = new ArrayList<>();
        for (Topic t : Topic.values()) {
            boolean on = state.containsKey(t);
            list.add(new TopicState(t, t.label(), on, on && state.get(t) == null));
        }
        return new Preferences(account.email(), account.verified(), list);
    }

    /** The account page: switches every topic to the state given. Changes only what differs. */
    @Transactional
    public Preferences update(long userId, Set<Topic> wanted) {
        Set<Topic> on = wanted.isEmpty() ? EnumSet.noneOf(Topic.class) : EnumSet.copyOf(wanted);
        Optional<Long> existing = accountSubscriber(userId);
        Map<Topic, Instant> now = existing.map(this::topics).orElse(Map.of());
        Set<Topic> add = EnumSet.noneOf(Topic.class);
        for (Topic t : on) {
            if (!now.containsKey(t) || now.get(t) == null) {
                add.add(t);
            }
        }
        optIn(userId, add, Source.ACCOUNT);
        if (existing.isPresent()) {
            for (Topic t : now.keySet()) {
                if (!on.contains(t)) {
                    leave(existing.get(), t, Source.ACCOUNT, null);
                }
            }
        }
        return preferences(userId);
    }

    // --- unsubscribe links (D102) --------------------------------------------------------------------

    record Key(long subscriberId, Long campaignId, Topic campaignTopic) {
    }

    Optional<Key> resolve(String key) {
        String k = key.strip();
        Optional<Key> recipient = jdbc.sql("""
                        SELECT r.subscriber_id, r.campaign_id, c.topic FROM campaign_recipient r
                        JOIN campaign c ON c.id = r.campaign_id
                        WHERE r.recipient_key = :k AND r.subscriber_id IS NOT NULL
                        """)
                .param("k", k)
                .query((rs, n) -> new Key(rs.getLong(1), rs.getLong(2), Topic.valueOf(rs.getString(3)))).optional();
        if (recipient.isPresent()) {
            return recipient;
        }
        return jdbc.sql("SELECT id FROM subscriber WHERE unsubscribe_key = :k").param("k", k)
                .query((rs, n) -> new Key(rs.getLong(1), null, null)).optional();
    }

    public UnsubscribeView lookup(String key) {
        Key k = resolve(key).orElseThrow(SubscriptionService::badLink);
        return view(k);
    }

    /** Leaves one topic, or all of them. Leaving a topic already left changes nothing. */
    @Transactional
    public UnsubscribeView unsubscribe(String key, Topic topic, boolean all) {
        Key k = resolve(key).orElseThrow(SubscriptionService::badLink);
        jdbc.sql("SELECT id FROM subscriber WHERE id = :s FOR UPDATE").param("s", k.subscriberId()).query(Long.class).single();
        Set<Topic> leaving = all ? topics(k.subscriberId()).keySet()
                : topic != null ? Set.of(topic) : k.campaignTopic() != null ? Set.of(k.campaignTopic()) : Set.of();
        for (Topic t : leaving) {
            leave(k.subscriberId(), t, Source.EMAIL_LINK, k.campaignId());
        }
        return view(k);
    }

    private UnsubscribeView view(Key k) {
        Map<Topic, Instant> topics = topics(k.subscriberId());
        return new UnsubscribeView(mask(recipient(k.subscriberId())), topics.keySet().stream().sorted().toList(),
                k.campaignTopic());
    }

    /** Takes a topic away, with a withdrawal event; returns whether it was there. */
    @Transactional
    boolean leave(long subscriberId, Topic topic, Source source, Long campaignId) {
        int removed = jdbc.sql("DELETE FROM subscriber_topic WHERE subscriber_id = :s AND topic = :t")
                .param("s", subscriberId).param("t", topic.name()).update();
        if (removed > 0) {
            event(subscriberId, topic, "WITHDRAWN", source, campaignId);
            log.info("Subscriber {} left {} ({})", subscriberId, topic, source);
        }
        return removed > 0;
    }

    // --- used by campaigns and the digest -------------------------------------------------------------

    /** Whether this subscriber may get this topic now (checked again just before each email, D107). */
    boolean canSend(long subscriberId, Topic topic) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM subscriber s JOIN subscriber_topic st ON st.subscriber_id = s.id "
                        + "AND st.topic = :t LEFT JOIN app_user u ON u.id = s.user_id WHERE s.id = :s AND " + CAN_SEND + ")")
                .param("s", subscriberId).param("t", topic.name()).query(Boolean.class).single();
    }

    /** Where email goes: the account's current address, or the address signed up. */
    /** The subscriber's language: the account's for a customer, else the page they signed up on (D110). */
    Lang language(long subscriberId) {
        return jdbc.sql("SELECT COALESCE(u.locale, s.locale) FROM subscriber s LEFT JOIN app_user u ON u.id = s.user_id WHERE s.id = :s")
                .param("s", subscriberId).query(String.class).optional().map(Lang::of).orElse(Lang.EN);
    }

    String recipient(long subscriberId) {
        return jdbc.sql("SELECT COALESCE(u.email, s.email) FROM subscriber s LEFT JOIN app_user u ON u.id = s.user_id WHERE s.id = :s")
                .param("s", subscriberId).query(String.class).single();
    }

    String unsubscribeKey(long subscriberId) {
        return jdbc.sql("SELECT unsubscribe_key FROM subscriber WHERE id = :s").param("s", subscriberId)
                .query(String.class).single();
    }

    // --- helpers ----------------------------------------------------------------------------------------

    private Optional<Long> accountSubscriber(long userId) {
        return jdbc.sql("SELECT id FROM subscriber WHERE user_id = :u").param("u", userId).query(Long.class).optional();
    }

    /**
     * The account's email was confirmed: a sign-up made with that address outside the account now belongs to it, so the
     * account page shows it and deleting the account ends it (D147). Its row is the one kept: links in emails already
     * sent point to it. An account row that has itself been mailed stays as it is.
     */
    @Transactional
    public void emailConfirmed(long userId) {
        Timestamp now = Timestamp.from(clock.instant());
        Optional<Long> guest = jdbc.sql("""
                        SELECT s.id FROM subscriber s JOIN app_user u ON u.email = s.email
                        WHERE u.id = :u AND u.email_verified_at IS NOT NULL AND s.user_id IS NULL FOR UPDATE OF s
                        """)
                .param("u", userId).query(Long.class).optional();
        if (guest.isEmpty()) {
            return;
        }
        Optional<Long> own = accountSubscriber(userId);
        if (own.isPresent()) {
            boolean mailed = jdbc.sql("SELECT EXISTS (SELECT 1 FROM campaign_recipient WHERE subscriber_id = :s)")
                    .param("s", own.get()).query(Boolean.class).single();
            if (mailed) {
                return;
            }
            record Chosen(Topic topic, Source source) {
            }
            List<Chosen> chosen = jdbc.sql("""
                            INSERT INTO subscriber_topic (subscriber_id, topic, source, subscribed_at, confirmed_at)
                            SELECT :g, topic, source, subscribed_at, confirmed_at FROM subscriber_topic WHERE subscriber_id = :s
                            ON CONFLICT (subscriber_id, topic) DO UPDATE
                                SET confirmed_at = COALESCE(subscriber_topic.confirmed_at, EXCLUDED.confirmed_at)
                            RETURNING topic, source
                            """)
                    .param("g", guest.get()).param("s", own.get())
                    .query((rs, n) -> new Chosen(Topic.valueOf(rs.getString(1)), Source.valueOf(rs.getString(2)))).list();
            jdbc.sql("DELETE FROM subscriber WHERE id = :s").param("s", own.get()).update();
            jdbc.sql("UPDATE subscriber SET user_id = :u, updated_at = :now WHERE id = :g")
                    .param("u", userId).param("g", guest.get()).param("now", now).update();
            chosen.forEach(c -> event(guest.get(), c.topic(), "GRANTED", c.source(), null));
            return;
        }
        jdbc.sql("UPDATE subscriber SET user_id = :u, updated_at = :now WHERE id = :g")
                .param("u", userId).param("g", guest.get()).param("now", now).update();
    }

    /**
     * The account's subscriber row: its own, or a footer sign-up with the same address (linked now, once the account
     * has proved the address is its own), or a new one.
     */
    private long forAccount(long userId) {
        Optional<Long> own = accountSubscriber(userId);
        if (own.isPresent()) {
            return own.get();
        }
        String email = jdbc.sql("SELECT email FROM app_user WHERE id = :u").param("u", userId).query(String.class).single();
        Timestamp now = Timestamp.from(clock.instant());
        int linked = jdbc.sql("""
                        UPDATE subscriber SET user_id = :u, updated_at = :now WHERE email = :e AND user_id IS NULL
                          AND EXISTS (SELECT 1 FROM app_user WHERE id = :u AND email_verified_at IS NOT NULL)
                        """)
                .param("u", userId).param("e", email).param("now", now).update();
        if (linked == 0) {
            jdbc.sql("""
                            INSERT INTO subscriber (email, user_id, unsubscribe_key, locale, created_at, updated_at)
                            VALUES (:e, :u, :k, (SELECT locale FROM app_user WHERE id = :u), :now, :now)
                            """)
                    .param("e", email).param("u", userId).param("k", randomKey()).param("now", now).update();
        }
        return accountSubscriber(userId).orElseThrow();
    }

    /** For a footer or guest sign-up: the row of the account with this address, else the address's own row. */
    private long forEmail(String email) {
        Optional<Long> account = jdbc.sql("SELECT s.id FROM subscriber s JOIN app_user u ON u.id = s.user_id WHERE u.email = :e")
                .param("e", email).query(Long.class).optional();
        if (account.isPresent()) {
            return account.get();
        }
        jdbc.sql("""
                        INSERT INTO subscriber (email, user_id, unsubscribe_key, locale, created_at, updated_at)
                        VALUES (:e, NULL, :k, :locale, :now, :now)
                        ON CONFLICT (email) WHERE user_id IS NULL DO UPDATE SET locale = EXCLUDED.locale
                            WHERE subscriber.confirmed_at IS NULL
                        """)
                // Marketing email goes out in the language of the page they signed up on (D110).
                .param("e", email).param("k", randomKey()).param("locale", com.blockandsole.shared.i18n.Lang.ofRequest().code()).param("now", Timestamp.from(clock.instant())).update();
        return jdbc.sql("SELECT id FROM subscriber WHERE email = :e AND user_id IS NULL").param("e", email)
                .query(Long.class).single();
    }

    /** The subscriber's topics with when each was confirmed (null while waiting). */
    private Map<Topic, Instant> topics(long subscriberId) {
        Map<Topic, Instant> map = new java.util.EnumMap<>(Topic.class);
        jdbc.sql("SELECT topic, confirmed_at FROM subscriber_topic WHERE subscriber_id = :s").param("s", subscriberId)
                .query((rs, n) -> {
                    Timestamp at = rs.getTimestamp(2);
                    map.put(Topic.valueOf(rs.getString(1)), at == null ? null : at.toInstant());
                    return null;
                }).list();
        return map;
    }

    private Optional<Instant> topicConfirmedAt(long subscriberId, Topic topic) {
        return jdbc.sql("SELECT confirmed_at FROM subscriber_topic WHERE subscriber_id = :s AND topic = :t AND confirmed_at IS NOT NULL")
                .param("s", subscriberId).param("t", topic.name())
                .query((rs, n) -> rs.getTimestamp(1).toInstant()).optional();
    }

    private void event(long subscriberId, Topic topic, String action, Source source, Long campaignId) {
        jdbc.sql("""
                        INSERT INTO consent_event (subscriber_id, email, topic, action, source, campaign_id, created_at)
                        VALUES (:s, :e, :t, :a, :src, :c, :now)
                        """)
                .param("s", subscriberId).param("e", recipient(subscriberId))
                .param("t", topic == null ? null : topic.name()).param("a", action).param("src", source.name())
                .param("c", campaignId, java.sql.Types.BIGINT).param("now", Timestamp.from(clock.instant())).update();
    }

    static ApiException badLink() {
        return new ApiException(ErrorCode.NOT_FOUND, "This link isn't valid. Use the link in your latest email.");
    }

    static String mask(String email) {
        int at = email.indexOf('@');
        if (at <= 1) {
            return "•••" + email.substring(Math.max(at, 0));
        }
        return email.charAt(0) + "•••" + email.substring(at);
    }

    static String randomKey() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static Set<Topic> topicsOf(List<Topic> list) {
        return list.stream().collect(Collectors.toCollection(() -> EnumSet.noneOf(Topic.class)));
    }
}
