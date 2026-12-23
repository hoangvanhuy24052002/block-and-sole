package com.blockandsole.notification;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

/**
 * Delivers queued email. Each batch is claimed with {@code FOR UPDATE SKIP LOCKED} in one short
 * statement, so several app instances never send the same message and no transaction stays open
 * while talking to the mail server. Failures retry with growing delays, then stop as FAILED.
 */
@Component
public class OutboxSender {

    private static final Logger log = LoggerFactory.getLogger(OutboxSender.class);
    private static final Duration CLAIM = Duration.ofMinutes(2);
    private static final List<Duration> BACKOFF = List.of(Duration.ofMinutes(1), Duration.ofMinutes(5),
            Duration.ofMinutes(15), Duration.ofMinutes(30), Duration.ofHours(1), Duration.ofHours(2),
            Duration.ofHours(4));

    private final JdbcClient jdbc;
    private final JavaMailSender mailSender;
    private final MailSettings settings;
    private final Clock clock;
    private final MarketingGate marketing;
    private final java.util.Map<String, OutboxTaskHandler> handlers = new java.util.HashMap<>();

    OutboxSender(JdbcClient jdbc, JavaMailSender mailSender, MailSettings settings, Clock clock,
                 List<OutboxTaskHandler> taskHandlers, MarketingGate marketing) {
        this.marketing = marketing;
        taskHandlers.forEach(h -> handlers.put(h.kind(), h));
        this.jdbc = jdbc;
        this.mailSender = mailSender;
        this.settings = settings;
        this.clock = clock;
    }

    record Claimed(long id, String kind, String recipient, String subject, String bodyText, String bodyHtml, int attempts,
                   String listUnsubscribe) {
    }

    /** Both at once, for callers that wait for the result (tests). Email that a task queues goes out the next time. */
    public int sendDue() {
        int sent = sendEmails();
        return sent + runTasks();
    }

    /** Sends the emails that are due now. May take minutes when the mail server is slow. */
    public int sendEmails() {
        return process(true);
    }

    /** Runs the due tasks that are not email: refunds and payment cancellations. */
    public int runTasks() {
        return process(false);
    }

    private int process(boolean emails) {
        Instant now = clock.instant();
        List<Claimed> batch = jdbc.sql("""
                        UPDATE outbox_message SET claimed_until = :claimedUntil, attempts = attempts + 1
                        WHERE id IN (
                            SELECT id FROM outbox_message
                            WHERE status = 'PENDING' AND next_attempt_at <= :now AND (kind = 'EMAIL') = :emails
                              AND (claimed_until IS NULL OR claimed_until < :now)
                            ORDER BY priority, next_attempt_at, id
                            LIMIT :limit
                            FOR UPDATE SKIP LOCKED)
                        RETURNING id, kind, recipient, subject, body_text, body_html, attempts, list_unsubscribe
                        """)
                .param("claimedUntil", Timestamp.from(now.plus(CLAIM)))
                .param("now", Timestamp.from(now))
                .param("emails", emails)
                .param("limit", settings.batchSize())
                .query(Claimed.class)
                .list();

        int sent = 0;
        for (Claimed message : batch) {
            try {
                if ("EMAIL".equals(message.kind())) {
                    if (message.listUnsubscribe() != null && !marketing.stillWanted(message.listUnsubscribe())) {
                        jdbc.sql("DELETE FROM outbox_message WHERE id = :id").param("id", message.id()).update();
                        continue;
                    }
                    deliver(message);
                } else {
                    OutboxTaskHandler handler = handlers.get(message.kind());
                    if (handler == null) {
                        throw new IllegalStateException("No handler for outbox kind " + message.kind());
                    }
                    handler.handle(message.recipient(), message.subject());
                }
                markSent(message.id());
                sent++;
            } catch (Exception e) {
                markFailed(message, e);
            }
        }
        return sent;
    }

    private void deliver(Claimed message) throws MessagingException {
        MimeMessage mime = mailSender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(mime, true, "UTF-8");
        helper.setFrom(settings.from());
        helper.setTo(message.recipient());
        helper.setSubject(message.subject());
        helper.setText(message.bodyText(), message.bodyHtml());
        if (message.listUnsubscribe() != null) {
            // One-click unsubscribe for marketing email (RFC 8058, D102).
            mime.setHeader("List-Unsubscribe", "<" + message.listUnsubscribe() + ">");
            mime.setHeader("List-Unsubscribe-Post", "List-Unsubscribe=One-Click");
        }
        mailSender.send(mime);
    }

    private void markSent(long id) {
        jdbc.sql("""
                        UPDATE outbox_message
                        SET status = 'SENT', sent_at = :now, claimed_until = NULL, body_text = NULL, body_html = NULL,
                            last_error = NULL
                        WHERE id = :id
                        """)
                .param("now", Timestamp.from(clock.instant()))
                .param("id", id)
                .update();
    }

    private void markFailed(Claimed message, Exception error) {
        boolean giveUp = message.attempts() >= settings.maxAttempts();
        Duration delay = BACKOFF.get(Math.min(message.attempts() - 1, BACKOFF.size() - 1));
        // Mail servers quote addresses in errors: masked, both in the log and in last_error.
        String reason = com.blockandsole.shared.error.LogSafe.of(error);
        // The id is enough to find the message; the recipient is personal data and stays out of logs.
        log.warn("Outbox message {} failed on attempt {}{}: {}", message.id(), message.attempts(),
                giveUp ? " (giving up)" : "", reason);
        jdbc.sql("""
                        UPDATE outbox_message
                        SET status = :status, next_attempt_at = :next, claimed_until = NULL, last_error = :error
                        WHERE id = :id
                        """)
                .param("status", giveUp ? "FAILED" : "PENDING")
                .param("next", Timestamp.from(clock.instant().plus(delay)))
                .param("error", reason.length() > 500 ? reason.substring(0, 500) : reason)
                .param("id", message.id())
                .update();
    }
}
