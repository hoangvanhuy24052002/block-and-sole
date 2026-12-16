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
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * Development only: a verified demo customer for trying the account pages, a demo staff member
 * (role STAFF) for trying two-step sign-in, and a demo administrator (role ADMIN) for the admin area (docs/setup.md).
 * Runs only with {@code app.seed.enabled=true}, which production never sets, and only when a demo
 * password is configured. Never overwrites an existing account.
 */
@Component
@ConditionalOnProperty(name = "app.seed.enabled", havingValue = "true")
class DemoAccountSeeder {

    static final String DEMO_EMAIL = "demo.customer@blockandsole.test";
    static final String DEMO_STAFF_EMAIL = "demo.staff@blockandsole.test";
    static final String DEMO_ADMIN_EMAIL = "demo.admin@blockandsole.test";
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
    @Order(20) // before the demo orders (devseed.OrderSeeder)
    @Transactional
    public void seed() {
        if (!StringUtils.hasText(password)) {
            return;
        }
        Instant now = clock.instant();
        if (users.findByEmail(DEMO_EMAIL).isEmpty()) {
            User user = create(DEMO_EMAIL, "Demo", "Customer", "CUSTOMER", now);
            jdbc.sql("INSERT INTO customer_profile (user_id, created_at, updated_at) VALUES (:id, :now, :now)")
                    .param("id", user.id())
                    .param("now", Timestamp.from(now))
                    .update();
            log.info("Demo customer account created (development only, see docs/setup.md)");
        }
        if (users.findByEmail(DEMO_STAFF_EMAIL).isEmpty()) {
            create(DEMO_STAFF_EMAIL, "Demo", "Staff", "STAFF", now);
            log.info("Demo staff account created (development only, see docs/setup.md)");
        }
        // Store staff work at one store (Phase 9): the demo one at Queen Street West, if it exists and has none yet.
        jdbc.sql("""
                        UPDATE app_user SET assigned_location_id = (SELECT id FROM location WHERE code = 'ST-TOR-01' AND active)
                        WHERE email = :email AND assigned_location_id IS NULL
                        """)
                .param("email", DEMO_STAFF_EMAIL).update();
        if (users.findByEmail(DEMO_ADMIN_EMAIL).isEmpty()) {
            create(DEMO_ADMIN_EMAIL, "Demo", "Admin", "ADMIN", now);
            log.info("Demo admin account created (development only, see docs/setup.md)");
        }
    }

    private User create(String email, String firstName, String lastName, String role, Instant now) {
        User user = new User(email, encoder.encode(password), firstName, lastName, now);
        user.grantRole(role, now);
        user.markEmailVerified(now);
        return users.saveAndFlush(user);
    }
}
