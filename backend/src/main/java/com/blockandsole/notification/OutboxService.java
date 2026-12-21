package com.blockandsole.notification;

import java.time.Clock;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Queues service email in the outbox table. Call it inside the transaction that causes the email:
 * the message is stored only if that transaction commits, and {@link OutboxSender} delivers it later.
 */
@Service
public class OutboxService {

    private final JdbcClient jdbc;
    private final EmailRenderer renderer;
    private final Clock clock;

    OutboxService(JdbcClient jdbc, EmailRenderer renderer, Clock clock) {
        this.jdbc = jdbc;
        this.renderer = renderer;
        this.clock = clock;
    }

    /**
     * Queues provider work (kind such as {@code PAYMENT_REFUND}) in the caller's transaction, so it
     * happens only if the change commits, and is retried until it succeeds.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueTask(String kind, String target, String reference) {
        jdbc.sql("""
                        INSERT INTO outbox_message (kind, recipient, subject, next_attempt_at, created_at)
                        VALUES (:kind, :target, :ref, :now, :now)
                        """)
                .param("kind", kind).param("target", target).param("ref", reference)
                .param("now", java.sql.Timestamp.from(clock.instant()))
                .update();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueEmail(String recipient, EmailContent content) {
        EmailRenderer.Rendered rendered = renderer.render(content);
        Instant now = clock.instant();
        jdbc.sql("""
                        INSERT INTO outbox_message (kind, recipient, subject, body_text, body_html, next_attempt_at, created_at)
                        VALUES ('EMAIL', :recipient, :subject, :text, :html, :now, :now)
                        """)
                .param("recipient", recipient)
                .param("subject", content.subject())
                .param("text", rendered.text())
                .param("html", rendered.html())
                .param("now", java.sql.Timestamp.from(now))
                .update();
    }

    /**
     * Queues a marketing email (D102, D107): already rendered, sent after any waiting service email, with a
     * one-click unsubscribe address. Returns the outbox row's id.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public long enqueueMarketing(String recipient, String subject, String text, String html, String listUnsubscribe) {
        java.sql.Timestamp now = java.sql.Timestamp.from(clock.instant());
        return jdbc.sql("""
                        INSERT INTO outbox_message (kind, recipient, subject, body_text, body_html, next_attempt_at, created_at,
                                                    priority, list_unsubscribe)
                        VALUES ('EMAIL', :recipient, :subject, :text, :html, :now, :now, 1, :unsub)
                        RETURNING id
                        """)
                .param("recipient", recipient).param("subject", subject).param("text", text).param("html", html)
                .param("now", now).param("unsub", listUnsubscribe)
                .query(Long.class).single();
    }
}
