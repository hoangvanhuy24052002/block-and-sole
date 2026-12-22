package com.blockandsole.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.mail.autoconfigure.MailSenderAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

/** The production mail settings in application.yml: encryption is required and a silent server is given up on. */
class MailSecurityTest {

    private final List<String> received = new CopyOnWriteArrayList<>();

    @Test
    void emailIsNeverSentWithoutEncryption() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread.ofVirtual().start(() -> plainServer(server));
            send(server.getLocalPort());
        }
        assertThat(received).isNotEmpty().noneMatch(l -> l.startsWith("MAIL") || l.startsWith("AUTH"));
    }

    @Test
    void aServerThatNeverAnswersIsGivenUpOn() throws Exception {
        try (ServerSocket silent = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Instant start = Instant.now();
            send(silent.getLocalPort());
            assertThat(Duration.between(start, Instant.now())).isLessThan(Duration.ofSeconds(10));
        }
    }

    private void send(int port) {
        new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(MailSenderAutoConfiguration.class))
                .withPropertyValues("spring.mail.host=127.0.0.1", "spring.mail.port=" + port,
                        "spring.mail.username=shop", "spring.mail.password=not-a-real-one")
                .run(context -> {
                    SimpleMailMessage message = new SimpleMailMessage();
                    message.setFrom("shop@example.com");
                    message.setTo("someone@example.com");
                    message.setText("Hello");
                    assertThatThrownBy(() -> context.getBean(JavaMailSender.class).send(message))
                            .isInstanceOf(MailException.class);
                });
    }

    /** Speaks SMTP but offers no STARTTLS, like a server someone tampered with on the way. */
    private void plainServer(ServerSocket server) {
        try (Socket socket = server.accept();
             BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))) {
            socket.getOutputStream().write("220 plain\r\n".getBytes(StandardCharsets.US_ASCII));
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                received.add(line);
                String answer = line.startsWith("EHLO") ? "250-plain\r\n250 AUTH LOGIN PLAIN\r\n" : "250 ok\r\n";
                socket.getOutputStream().write(answer.getBytes(StandardCharsets.US_ASCII));
            }
        } catch (IOException e) {
            // The client hung up: that is the point.
        }
    }
}
