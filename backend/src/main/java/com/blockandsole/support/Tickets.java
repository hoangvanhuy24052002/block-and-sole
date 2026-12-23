package com.blockandsole.support;

import com.blockandsole.notification.EmailContent;
import com.blockandsole.notification.InAppNotificationService;
import com.blockandsole.notification.InAppNotificationService.Topic;
import com.blockandsole.notification.MailSettings;
import com.blockandsole.notification.OutboxService;
import com.blockandsole.support.AttachmentStore.Checked;
import com.blockandsole.support.SupportApi.AttachmentView;
import com.blockandsole.support.SupportApi.StoreRef;
import com.blockandsole.shared.i18n.Lang;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Ticket rows, messages, attachments, history and emails shared by the customer and staff services. */
@Component
class Tickets {

    private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();
    static final Duration LINK_LIFETIME = Duration.ofDays(180);

    static final Map<String, String> CATEGORY_NAMES = Map.of("ORDER", "Order", "PAYMENT", "Payment",
            "SHIPPING", "Shipping", "RETURNS", "Returns and exchanges", "PRODUCT", "Product and sizing",
            "ACCOUNT", "Account", "OTHER", "Other");

    /** The starting priority of each category (D96); staff can change it. */
    static String startingPriority(String category) {
        return switch (category) {
            case "PAYMENT" -> "HIGH";
            case "ORDER", "SHIPPING", "RETURNS" -> "NORMAL";
            default -> "LOW";
        };
    }

    private final JdbcClient jdbc;
    private final AttachmentStore files;
    private final OutboxService outbox;
    private final InAppNotificationService notifications;
    private final MailSettings mail;
    private final Clock clock;

    Tickets(JdbcClient jdbc, AttachmentStore files, OutboxService outbox, InAppNotificationService notifications,
            MailSettings mail, Clock clock) {
        this.jdbc = jdbc;
        this.files = files;
        this.outbox = outbox;
        this.notifications = notifications;
        this.mail = mail;
        this.clock = clock;
    }

    Clock clock() {
        return clock;
    }

    /** The facts every step needs. {@code email}: the account's current email, or the guest's. */
    record Facts(long id, String number, Long userId, boolean guest, String email, String name, String category,
                 String priority, String status, String subject, String orderNumber, Long locationId, Long assignedTo,
                 long version, Lang lang) {
    }

    private static final String FACTS = """
            SELECT t.id, t.ticket_number, t.user_id, t.guest, COALESCE(u.email, t.email) AS email,
                   COALESCE(u.first_name, t.name) AS name, t.category, t.priority, t.status, t.subject, t.order_number,
                   t.location_id, t.assigned_to, t.version, COALESCE(u.locale, t.locale) AS locale
            FROM support_ticket t LEFT JOIN app_user u ON u.id = t.user_id
            """;

    Facts facts(long id, boolean lock) {
        return jdbc.sql(FACTS + " WHERE t.id = :id" + (lock ? " FOR UPDATE OF t" : ""))
                .param("id", id).query((rs, n) -> new Facts(rs.getLong("id"), rs.getString("ticket_number"),
                        (Long) rs.getObject("user_id"), rs.getBoolean("guest"), rs.getString("email"), rs.getString("name"),
                        rs.getString("category"), rs.getString("priority"), rs.getString("status"), rs.getString("subject"),
                        rs.getString("order_number"), (Long) rs.getObject("location_id"), (Long) rs.getObject("assigned_to"),
                        rs.getLong("version"), Lang.of(rs.getString("locale"))))
                .single();
    }

    String newNumber() {
        while (true) {
            StringBuilder b = new StringBuilder("SR-");
            for (int i = 0; i < 8; i++) {
                b.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
            }
            String n = b.toString();
            if (!jdbc.sql("SELECT EXISTS (SELECT 1 FROM support_ticket WHERE ticket_number = :n)").param("n", n)
                    .query(Boolean.class).single()) {
                return n;
            }
        }
    }

    long insertTicket(Long userId, boolean guest, String email, String name, String category, String subject,
                      String orderNumber, Long locationId) {
        Timestamp now = Timestamp.from(clock.instant());
        return jdbc.sql("""
                        INSERT INTO support_ticket (ticket_number, user_id, guest, email, name, category, priority, subject,
                                                    order_number, location_id, locale, last_message_at, created_at, updated_at)
                        VALUES (:n, :u, :guest, :email, :name, :cat, :prio, :subject, :order, :loc, :locale, :now, :now, :now)
                        RETURNING id
                        """)
                .param("n", newNumber()).param("u", userId, java.sql.Types.BIGINT).param("guest", guest)
                .param("email", email).param("name", name).param("cat", category).param("prio", startingPriority(category))
                .param("subject", subject).param("order", orderNumber, java.sql.Types.VARCHAR)
                .param("loc", locationId, java.sql.Types.BIGINT).param("now", now)
                .param("locale", com.blockandsole.shared.i18n.Lang.ofRequest().code())
                .query(Long.class).single();
    }

    /** Stores the message and its checked files; files written are removed again if the transaction rolls back. */
    long addMessage(long ticketId, String authorType, Long authorId, String body, boolean internal, List<Checked> attachments) {
        Timestamp now = Timestamp.from(clock.instant());
        long id = jdbc.sql("""
                        INSERT INTO support_message (ticket_id, author_type, author_id, body, internal, created_at)
                        VALUES (:t, :type, :a, :body, :internal, :now) RETURNING id
                        """)
                .param("t", ticketId).param("type", authorType).param("a", authorId, java.sql.Types.BIGINT)
                .param("body", body.strip()).param("internal", internal).param("now", now)
                .query(Long.class).single();
        List<String> written = new ArrayList<>();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    written.forEach(files::delete);
                }
            }
        });
        for (Checked f : attachments) {
            String key = files.store(f);
            written.add(key);
            jdbc.sql("""
                            INSERT INTO support_attachment (message_id, storage_key, media_type, file_size, width, height,
                                                            content_hash, created_at)
                            VALUES (:m, :key, :type, :size, :w, :h, :hash, :now)
                            """)
                    .param("m", id).param("key", key).param("type", f.image().format().mediaType())
                    .param("size", f.image().bytes().length).param("w", f.image().width()).param("h", f.image().height())
                    .param("hash", f.image().sha256()).param("now", now).update();
        }
        if (!internal) {
            // A customer's message raises the version, so staff can't close the ticket from a page without it (I47).
            jdbc.sql("""
                            UPDATE support_ticket SET last_message_at = :now, updated_at = :now, version = version + :seen
                            WHERE id = :t
                            """)
                    .param("now", now).param("seen", "STAFF".equals(authorType) ? 0 : 1).param("t", ticketId).update();
        }
        return id;
    }

    void event(long ticketId, String event, String from, String to, Long actorId) {
        jdbc.sql("""
                        INSERT INTO support_event (ticket_id, event, from_value, to_value, actor_id, created_at)
                        VALUES (:t, :e, :f, :to, :a, :now)
                        """)
                .param("t", ticketId).param("e", event).param("f", from, java.sql.Types.VARCHAR)
                .param("to", to, java.sql.Types.VARCHAR).param("a", actorId, java.sql.Types.BIGINT)
                .param("now", Timestamp.from(clock.instant())).update();
    }

    /** Moves the ticket to {@code status}, recording resolve and close times, and writes the history row. */
    void setStatus(Facts t, String status, Long actorId) {
        if (t.status().equals(status)) {
            return;
        }
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.sql("""
                        UPDATE support_ticket SET status = CAST(:s AS VARCHAR),
                            resolved_at = CASE WHEN CAST(:s AS VARCHAR) = 'RESOLVED' THEN CAST(:now AS TIMESTAMPTZ)
                                               WHEN CAST(:s AS VARCHAR) = 'CLOSED' THEN resolved_at END,
                            closed_at = CASE WHEN CAST(:s AS VARCHAR) = 'CLOSED' THEN CAST(:now AS TIMESTAMPTZ) END,
                            version = version + 1, updated_at = CAST(:now AS TIMESTAMPTZ)
                        WHERE id = :id
                        """)
                .param("s", status).param("now", now).param("id", t.id()).update();
        event(t.id(), "STATUS", t.status(), status, actorId);
    }

    /** Attachments of each message, keyed by message id. */
    Map<Long, List<AttachmentView>> attachments(long ticketId) {
        Map<Long, List<AttachmentView>> out = new HashMap<>();
        jdbc.sql("""
                        SELECT a.id, a.message_id, a.media_type, a.width, a.height, a.file_size
                        FROM support_attachment a JOIN support_message m ON m.id = a.message_id
                        WHERE m.ticket_id = :t ORDER BY a.id
                        """)
                .param("t", ticketId)
                .query((rs, n) -> out.computeIfAbsent(rs.getLong("message_id"), k -> new ArrayList<>())
                        .add(new AttachmentView(rs.getLong("id"), rs.getString("media_type"), rs.getInt("width"),
                                rs.getInt("height"), rs.getInt("file_size"))))
                .list();
        return out;
    }

    record File(byte[] bytes, String mediaType) {
    }

    /** An attachment of this ticket; {@code staffOnly} lets staff read files on internal notes too. */
    File file(long ticketId, long attachmentId, boolean includeInternal) {
        return jdbc.sql("""
                        SELECT a.storage_key, a.media_type FROM support_attachment a JOIN support_message m ON m.id = a.message_id
                        WHERE a.id = :a AND m.ticket_id = :t AND (:internal OR NOT m.internal)
                        """)
                .param("a", attachmentId).param("t", ticketId).param("internal", includeInternal)
                .query((rs, n) -> new File(files.read(rs.getString("storage_key")), rs.getString("media_type")))
                .optional().orElseThrow(() -> com.blockandsole.shared.error.ApiException.notFound("Attachment"));
    }

    StoreRef store(Long locationId) {
        if (locationId == null) {
            return null;
        }
        return jdbc.sql("SELECT id, name, city FROM location WHERE id = :id").param("id", locationId)
                .query((rs, n) -> new StoreRef(rs.getLong("id"), rs.getString("name"), rs.getString("city")))
                .optional().orElse(null);
    }

    List<StoreRef> listedStores() {
        return jdbc.sql("SELECT id, name, city FROM location WHERE listed AND active ORDER BY province, city, name")
                .query((rs, n) -> new StoreRef(rs.getLong("id"), rs.getString("name"), rs.getString("city"))).list();
    }

    boolean isListedStore(long id) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM location WHERE id = :id AND listed AND active)").param("id", id)
                .query(Boolean.class).single();
    }

    // --- guest links -----------------------------------------------------------------------------

    /** A new private link token for a guest ticket; only its hash is stored. */
    String newLink(long ticketId) {
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        jdbc.sql("INSERT INTO support_link (ticket_id, token_hash, expires_at, created_at) VALUES (:t, :h, :exp, :now)")
                .param("t", ticketId).param("h", sha256(token))
                .param("exp", Timestamp.from(clock.instant().plus(LINK_LIFETIME)))
                .param("now", Timestamp.from(clock.instant())).update();
        return token;
    }

    java.util.Optional<Long> byToken(String token) {
        return jdbc.sql("""
                        SELECT l.ticket_id FROM support_link l JOIN support_ticket t ON t.id = l.ticket_id
                        WHERE l.token_hash = :h AND l.expires_at > :now AND t.guest
                        """)
                .param("h", sha256(token.strip())).param("now", Timestamp.from(clock.instant()))
                .query(Long.class).optional();
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // --- telling the customer --------------------------------------------------------------------

    /** Where the customer reads the ticket: their account page, or a fresh private link for a guest. */
    private String link(Facts t) {
        if (t.guest() || t.userId() == null) {
            return mail.link(t.lang(), "/help/contact/ticket#token=" + newLink(t.id()));
        }
        return mail.link(t.lang(), "/account/support/" + t.number());
    }

    private static String accountPath(Facts t) {
        return "/account/support/" + t.number();
    }

    void emailReceived(Facts t) {
        Lang l = t.lang();
        outbox.enqueueEmail(t.email(), new EmailContent(
                l.t("We've received your message " + t.number(), "Nous avons reçu votre message " + t.number()),
                EmailContent.hi(l, t.name()),
                List.of(l.t("Thanks for getting in touch about \"" + t.subject() + "\". Your ticket number is " + t.number() + ".",
                                "Merci de nous avoir écrit au sujet de « " + t.subject() + " ». Votre numéro de demande est "
                                + t.number() + "."),
                        l.t("We usually reply within one business day. We'll email you as soon as we do.",
                                "Nous répondons habituellement en un jour ouvrable. Nous vous écrirons dès que ce sera fait.")),
                viewTicket(l), link(t),
                t.guest()
                        ? l.t("This link opens your ticket only. Keep it private.", "Ce lien ouvre seulement votre demande. Gardez-le privé.")
                        : l.t("You can follow every ticket in your account.", "Vous pouvez suivre toutes vos demandes dans votre compte."),
                l));
    }

    private static String viewTicket(Lang l) {
        return l.t("View your ticket", "Voir votre demande");
    }

    void emailReply(Facts t, String staffName, String body) {
        Lang l = t.lang();
        List<String> paragraphs = new ArrayList<>();
        paragraphs.add(l.t(staffName + " from Block & Sole replied to your ticket " + t.number() + " (\"" + t.subject() + "\"):",
                staffName + ", de Block & Sole, a répondu à votre demande " + t.number() + " (« " + t.subject() + " ») :"));
        for (String p : body.strip().split("\\R\\s*\\R")) {
            if (!p.isBlank()) {
                paragraphs.add(p.strip());
            }
        }
        boolean closed = "CLOSED".equals(t.status());
        paragraphs.add(closed
                ? l.t("This ticket is closed, so it can't take replies. Need more help? Open a new ticket and mention " + t.number() + ".",
                        "Cette demande est fermée et n’accepte plus de réponses. Besoin d’aide? Ouvrez une nouvelle demande et mentionnez " + t.number() + ".")
                : l.t("Reply from your ticket page so the whole conversation stays together.",
                        "Répondez depuis la page de votre demande pour garder toute la conversation au même endroit."));
        outbox.enqueueEmail(t.email(), new EmailContent(
                l.t("New reply on your ticket " + t.number(), "Nouvelle réponse à votre demande " + t.number()),
                EmailContent.hi(l, t.name()), paragraphs, closed ? viewTicket(l) : l.t("View and reply", "Voir et répondre"), link(t), null, l));
        notifications.notify(t.guest() ? null : t.userId(), Topic.SUPPORT,
                l.t("New reply on " + t.number(), "Nouvelle réponse : " + t.number()),
                l.t(staffName + " replied to \"" + t.subject() + "\".", staffName + " a répondu à « " + t.subject() + " »."),
                accountPath(t));
    }

    void emailResolved(Facts t) {
        Lang l = t.lang();
        outbox.enqueueEmail(t.email(), new EmailContent(
                l.t("Your ticket " + t.number() + " is resolved", "Votre demande " + t.number() + " est résolue"),
                EmailContent.hi(l, t.name()),
                List.of(l.t("We've marked your ticket \"" + t.subject() + "\" as resolved.",
                                "Nous avons marqué votre demande « " + t.subject() + " » comme résolue."),
                        l.t("Not sorted yet? Reply within 14 days and we'll pick it up again. After that the ticket closes.",
                                "Ce n’est pas réglé? Répondez d’ici 14 jours et nous reprendrons le dossier. Ensuite, la demande se ferme.")),
                viewTicket(l), link(t), null, l));
        notifications.notify(t.guest() ? null : t.userId(), Topic.SUPPORT,
                l.t(t.number() + " is resolved", t.number() + " est résolue"),
                l.t("We've marked \"" + t.subject() + "\" as resolved. Reply within 14 days to reopen it.",
                        "Nous avons marqué « " + t.subject() + " » comme résolue. Répondez d’ici 14 jours pour la rouvrir."),
                accountPath(t));
    }
}
