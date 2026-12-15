package com.blockandsole.auth;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * Development only: a verified demo customer for trying the account pages (docs/setup.md).
 * Runs only with {@code app.seed.enabled=true}, which production never sets, and only when a demo
 * password is configured. Never overwrites an existing account.
 */
@Component
@ConditionalOnProperty(name = "app.seed.enabled", havingValue = "true")
class DemoAccountSeeder {

    static final String DEMO_EMAIL = "demo.customer@blockandsole.test";
    private static final Logger log = LoggerFactory.getLogger(DemoAccountSeeder.class);

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final String password;

    DemoAccountSeeder(UserRepository users, PasswordEncoder encoder, JdbcClient jdbc, Clock clock,
                      @Value("${app.seed.demo-password:}") String password) {
        this.users = users;
        this.encoder = encoder;
        this.jdbc = jdbc;
        this.clock = clock;
        this.password = password;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void seed() {
        if (!StringUtils.hasText(password) || users.findByEmail(DEMO_EMAIL).isPresent()) {
            return;
        }
        Instant now = clock.instant();
        User user = new User(DEMO_EMAIL, encoder.encode(password), "Demo", "Customer", now);
        user.grantRole("CUSTOMER", now);
        user.markEmailVerified(now);
        users.saveAndFlush(user);
        jdbc.sql("INSERT INTO customer_profile (user_id, created_at, updated_at) VALUES (:id, :now, :now)")
                .param("id", user.id())
                .param("now", Timestamp.from(now))
                .update();
        log.info("Demo customer account created (development only, see docs/setup.md)");
    }
}
