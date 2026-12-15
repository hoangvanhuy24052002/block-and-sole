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
}
