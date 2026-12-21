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
 * Development-only store details for the demo stores (Phase 14): an invented street address, phone, hours and
 * one holiday, so the store locator has something to show. Stores that already have details are left alone.
 */
@Component
@ConditionalOnProperty(name = "app.seed.enabled", havingValue = "true")
class StoreSeeder {

    private static final Logger log = LoggerFactory.getLogger(StoreSeeder.class);

    private final JdbcClient jdbc;

    StoreSeeder(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(35)
    void onReady() {
        int toronto = details("ST-TOR-01", "queen-street-west", "418 Queen Street West", "M5V 2A7", "416-555-0142",
                "America/Toronto", "Our flagship on Queen West: the full range, release pickups and same-day collection.");
        int vancouver = details("ST-VAN-01", "granville-street", "905 Granville Street", "V6Z 1L3", "604-555-0188",
                "America/Vancouver", "Downtown Vancouver, two blocks from the SkyTrain. Order online and collect here.");
        if (toronto + vancouver > 0) {
            log.info("Demo store details: {} store(s) filled in", toronto + vancouver);
        }
    }

    private int details(String code, String slug, String line1, String postal, String phone, String zone, String description) {
        Long id = jdbc.sql("""
                        UPDATE location SET slug = :slug, address_line1 = :line1, postal_code = :postal, phone = :phone,
                            time_zone = :zone, description = :description, offers_pickup = TRUE, listed = TRUE
                        WHERE code = :code AND type = 'STORE' AND slug IS NULL AND city IS NOT NULL AND province IS NOT NULL
                        RETURNING id
                        """)
                .param("slug", slug).param("line1", line1).param("postal", postal).param("phone", phone)
                .param("zone", zone).param("description", description).param("code", code)
                .query(Long.class).optional().orElse(null);
        if (id == null) {
            return 0;
        }
        jdbc.sql("""
                        INSERT INTO store_hours (location_id, day_of_week, opens_at, closes_at) VALUES
                            (:id, 1, '10:00', '20:00'), (:id, 2, '10:00', '20:00'), (:id, 3, '10:00', '20:00'),
                            (:id, 4, '10:00', '21:00'), (:id, 5, '10:00', '21:00'), (:id, 6, '10:00', '19:00'),
                            (:id, 7, '11:00', '18:00')
                        ON CONFLICT DO NOTHING
                        """)
                .param("id", id).update();
        jdbc.sql("""
                        INSERT INTO store_holiday_hours (location_id, on_date, opens_at, closes_at, note) VALUES
                            (:id, make_date(extract(year FROM now())::int, 12, 25), NULL, NULL, 'Christmas Day'),
                            (:id, make_date(extract(year FROM now())::int, 12, 26), '12:00', '17:00', 'Boxing Day')
                        ON CONFLICT DO NOTHING
                        """)
                .param("id", id).update();
        return 1;
    }
}
