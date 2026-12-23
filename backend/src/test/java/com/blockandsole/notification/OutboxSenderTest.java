package com.blockandsole.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import com.blockandsole.IntegrationTest;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class OutboxSenderTest {

    @MockitoBean
    JavaMailSender mailSender;

    @Autowired
    OutboxService outbox;

    @Autowired
    OutboxSender sender;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @BeforeEach
    void setUp() {
        reset(mailSender);
        when(mailSender.createMimeMessage()).thenAnswer(i -> new MimeMessage(Session.getInstance(new Properties())));
        // Earlier tests in this context may have queued mail; start from a clean queue.
        jdbc.sql("UPDATE outbox_message SET status = 'SENT' WHERE status = 'PENDING'").update();
    }

    private String queue() {
        String recipient = "r" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        tx.executeWithoutResult(s -> outbox.enqueueEmail(recipient, new EmailContent("Hello <there>", "Hi Avery,",
                List.of("Line with <b>markup</b> & more"), "Open", "https://example.com/a?b=1&c=2", null)));
        return recipient;
    }

    private String column(String recipient, String column) {
        return jdbc.sql("SELECT " + column + "::text FROM outbox_message WHERE recipient = :r")
                .param("r", recipient).query(String.class).list().get(0);
    }

    @Test
    void deliversQueuedEmailAndForgetsTheBody() throws Exception {
        String recipient = queue();
        assertThat(column(recipient, "body_html")).contains("&lt;b&gt;markup&lt;/b&gt; &amp; more")
                .doesNotContain("<b>markup");

        assertThat(sender.sendDue()).isEqualTo(1);

        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        Mockito.verify(mailSender).send(sent.capture());
        assertThat(sent.getValue().getAllRecipients()[0].toString()).isEqualTo(recipient);
        assertThat(sent.getValue().getSubject()).isEqualTo("Hello <there>");
        assertThat(column(recipient, "status")).isEqualTo("SENT");
        assertThat(column(recipient, "body_text")).isNull();
    }

    @Test
    void failuresAreRetriedLaterThenGivenUp() {
        doThrow(new MailSendException("SMTP down")).when(mailSender).send(any(MimeMessage.class));
        String recipient = queue();

        assertThat(sender.sendDue()).isZero();
        assertThat(column(recipient, "status")).isEqualTo("PENDING");
        assertThat(column(recipient, "attempts")).isEqualTo("1");
        assertThat(column(recipient, "last_error")).contains("SMTP down");
        // Not due again straight away.
        assertThat(sender.sendDue()).isZero();
        assertThat(column(recipient, "attempts")).isEqualTo("1");

        jdbc.sql("UPDATE outbox_message SET attempts = 7, next_attempt_at = now() - interval '1 minute' WHERE recipient = :r")
                .param("r", recipient).update();
        sender.sendDue();
        assertThat(column(recipient, "status")).isEqualTo("FAILED");
    }

    @Test
    void refundsAndOtherTasksDoNotWaitForEmail() {
        String recipient = queue();
        long task = jdbc.sql("""
                        INSERT INTO outbox_message (kind, recipient, subject, next_attempt_at)
                        VALUES ('PAYMENT_CANCEL', 'pi_unknown', 'x', now() - INTERVAL '1 minute') RETURNING id
                        """).query(Long.class).single();

        sender.runTasks();
        assertThat(column(recipient, "attempts")).as("the email was left alone").isEqualTo("0");
        assertThat(jdbc.sql("SELECT attempts FROM outbox_message WHERE id = :id").param("id", task)
                .query(Integer.class).single()).isEqualTo(1);

        assertThat(sender.sendEmails()).isEqualTo(1);
        assertThat(column(recipient, "status")).isEqualTo("SENT");
    }
}
