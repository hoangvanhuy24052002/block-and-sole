package com.blockandsole.devseed;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Development-only demo coupons, one of each kind, until coupons are managed in admin (Phase 10).
 * Existing codes are left as they are.
 */
@Component
@ConditionalOnProperty(name = "app.seed.enabled", havingValue = "true")
class CouponSeeder {

    private static final Logger log = LoggerFactory.getLogger(CouponSeeder.class);

    private final JdbcClient jdbc;

    CouponSeeder(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(30)
    void onReady() {
        int added = jdbc.sql("""
                INSERT INTO coupon (code, description, type, value, buy_quantity, get_quantity, min_spend,
                                    per_customer_limit, members_only) VALUES
                    ('WELCOME10', '10% off your order', 'PERCENT', 10, NULL, NULL, 0, 1, FALSE),
                    ('SAVE20', '$20 off orders of $100 or more', 'FIXED', 20, NULL, NULL, 100, NULL, FALSE),
                    ('FREESHIP', 'Free standard delivery', 'FREE_SHIPPING', 0, NULL, NULL, 0, NULL, FALSE),
                    ('PAIRUP', 'Buy one, get the second pair half price', 'BUY_X_GET_Y', 50, 1, 1, 0, NULL, FALSE),
                    ('MEMBER15', '15% off for members', 'PERCENT', 15, NULL, NULL, 0, NULL, TRUE)
                ON CONFLICT (code) DO NOTHING
                """).update();
        if (added > 0) {
            log.info("Demo coupons: {} added", added);
        }
    }
}
