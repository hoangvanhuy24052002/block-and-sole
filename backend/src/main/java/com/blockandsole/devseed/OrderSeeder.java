package com.blockandsole.devseed;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Development only (spec section 6): demo orders in different states for the demo customer, so order
 * history, tracking and invoices can be tried without paying, and sample reviews labelled as demo data.
 * Written straight into the tables (no stock movement or payment); safe to run twice.
 */
@Component
@ConditionalOnProperty(name = "app.seed.enabled", havingValue = "true")
class OrderSeeder {

    private static final Logger log = LoggerFactory.getLogger(OrderSeeder.class);
    private static final String CUSTOMER = "demo.customer@blockandsole.test";
    private static final BigDecimal HST = new BigDecimal("0.13");

    private final JdbcClient jdbc;
    private final Clock clock;

    OrderSeeder(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    private record Variant(long id, String sku, String product, String brand, String colour, String size,
                           String taxCategory, BigDecimal price) {
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(40)
    @Transactional
    void onReady() {
        seedOrders();
        seedReviews();
    }

    private void seedOrders() {
        Long userId = jdbc.sql("SELECT id FROM app_user WHERE lower(email) = :e").param("e", CUSTOMER)
                .query(Long.class).optional().orElse(null);
        if (userId == null || jdbc.sql("SELECT count(*) FROM customer_order WHERE order_number LIKE 'BS-DEMO%'")
                .query(Integer.class).single() > 0) {
            return;
        }
        List<Variant> variants = jdbc.sql("""
                        SELECT v.id, v.sku, p.name AS product, b.name AS brand, c.name AS colour, v.size_label,
                               p.tax_category, COALESCE(c.sale_price, c.regular_price) AS price
                        FROM product_variant v JOIN colourway c ON c.id = v.colourway_id JOIN product p ON p.id = c.product_id
                        JOIN brand b ON b.id = p.brand_id
                        WHERE p.status <> 'ARCHIVED' ORDER BY p.id, c.position, v.id LIMIT 60
                        """)
                .query((rs, n) -> new Variant(rs.getLong("id"), rs.getString("sku"), rs.getString("product"),
                        rs.getString("brand"), rs.getString("colour"), rs.getString("size_label"),
                        rs.getString("tax_category"), rs.getBigDecimal("price")))
                .list();
        if (variants.size() < 3) {
            return;
        }
        Instant now = clock.instant();
        order(userId, "BS-DEMO0001", variants.get(0), "CONFIRMED", now.minus(Duration.ofHours(3)), null);
        long shipped = order(userId, "BS-DEMO0002", variants.get(variants.size() / 2), "SHIPPED",
                now.minus(Duration.ofDays(3)), "SHIPPED");
        long delivered = order(userId, "BS-DEMO0003", variants.get(variants.size() - 1), "DELIVERED",
                now.minus(Duration.ofDays(12)), "DELIVERED");
        log.info("Demo orders added for {} (ids {}, {} and more)", CUSTOMER, shipped, delivered);
    }

    private long order(long userId, String number, Variant v, String status, Instant placed, String shipment) {
        BigDecimal subtotal = v.price();
        BigDecimal shipping = subtotal.compareTo(new BigDecimal("99")) >= 0 ? BigDecimal.ZERO : new BigDecimal("9.99");
        BigDecimal tax = subtotal.add(shipping).multiply(HST).setScale(2, RoundingMode.HALF_UP);
        BigDecimal total = subtotal.add(shipping).add(tax);
        long id = jdbc.sql("""
                        INSERT INTO customer_order (order_number, user_id, email, first_name, last_name, delivery_method,
                            ship_line1, ship_city, ship_province, ship_postal_code, tax_province, subtotal, shipping, tax,
                            total, status, payment_status, expires_at, paid_at, created_at, updated_at)
                        VALUES (:n, :u, :e, 'Demo', 'Customer', 'STANDARD', '100 Queen St W', 'Toronto', 'ON', 'M5H 2N2',
                            'ON', :sub, :ship, :tax, :total, :status, 'PAID', :exp, :at, :at, :at)
                        RETURNING id
                        """)
                .param("n", number).param("u", userId).param("e", CUSTOMER).param("sub", subtotal).param("ship", shipping)
                .param("tax", tax).param("total", total).param("status", status)
                .param("exp", Timestamp.from(placed.plus(Duration.ofMinutes(15)))).param("at", Timestamp.from(placed))
                .query(Long.class).single();
        long itemId = jdbc.sql("""
                        INSERT INTO order_item (order_id, variant_id, sku, product_name, brand_name, colourway, size_label,
                            tax_category, unit_price, quantity, line_subtotal, discount, line_total)
                        VALUES (:o, :v, :sku, :p, :b, :c, :s, :tc, :price, 1, :price, 0, :price) RETURNING id
                        """)
                .param("o", id).param("v", v.id()).param("sku", v.sku()).param("p", v.product()).param("b", v.brand())
                .param("c", v.colour()).param("s", v.size()).param("tc", v.taxCategory()).param("price", subtotal)
                .query(Long.class).single();
        jdbc.sql("INSERT INTO order_tax (order_id, tax_type, rate, amount) VALUES (:o, 'HST', :r, :a)")
                .param("o", id).param("r", HST).param("a", tax).update();
        // Payment two minutes after placing, then a step every 12 hours; delivery two days after shipping.
        // The oldest demo order is far enough back that no step lands in the future.
        String previous = null;
        Instant at = placed;
        Instant shippedAt = null;
        Instant deliveredAt = null;
        for (String step : steps(status)) {
            if ("CONFIRMED".equals(step)) {
                at = placed.plus(Duration.ofMinutes(2));
            } else if ("DELIVERED".equals(step)) {
                at = at.plus(Duration.ofDays(2));
            } else if (previous != null) {
                at = at.plus(Duration.ofHours(12));
            }
            history(id, "ORDER", previous, step, at);
            if ("AWAITING_PAYMENT".equals(step)) {
                history(id, "PAYMENT", null, "PENDING", at);
                history(id, "PAYMENT", "PENDING", "PAID", at.plus(Duration.ofMinutes(2)));
            }
            if ("SHIPPED".equals(step)) {
                shippedAt = at;
            }
            if ("DELIVERED".equals(step)) {
                deliveredAt = at;
            }
            previous = step;
        }
        if (shipment != null && shippedAt != null) {
            long sid = jdbc.sql("""
                            INSERT INTO shipment (order_id, carrier, tracking_number, status, shipped_at, delivered_at)
                            VALUES (:o, 'CANADA_POST', :t, :s, :at, :d) RETURNING id
                            """)
                    .param("o", id).param("t", "7023" + number.substring(7) + "4410").param("s", shipment)
                    .param("at", Timestamp.from(shippedAt))
                    .param("d", deliveredAt == null ? null : Timestamp.from(deliveredAt))
                    .query(Long.class).single();
            jdbc.sql("INSERT INTO shipment_item (shipment_id, order_item_id, quantity) VALUES (:s, :i, 1)")
                    .param("s", sid).param("i", itemId).update();
        }
        return id;
    }

    private static List<String> steps(String status) {
        List<String> all = List.of("AWAITING_PAYMENT", "CONFIRMED", "PROCESSING", "PACKED", "SHIPPED", "DELIVERED");
        return all.subList(0, all.indexOf(status) + 1);
    }

    private void history(long orderId, String field, String from, String to, Instant at) {
        jdbc.sql("""
                        INSERT INTO order_status_history (order_id, field, from_status, to_status, note, created_at)
                        VALUES (:o, :f, :from, :to, 'Demo data', :at)
                        """)
                .param("o", orderId).param("f", field).param("from", from).param("to", to)
                .param("at", Timestamp.from(at)).update();
    }

    /** A few sample reviews per product on the first products, all marked as demo data. */
    private void seedReviews() {
        if (jdbc.sql("SELECT count(*) FROM product_review WHERE demo").query(Integer.class).single() > 0) {
            return;
        }
        int added = jdbc.sql("""
                INSERT INTO product_review (product_id, author_name, rating, title, body, fit, size_label, demo, created_at, updated_at)
                SELECT p.id, s.author, s.rating, s.title, s.body, s.fit, s.size, TRUE,
                       now() - (s.days || ' days')::interval, now() - (s.days || ' days')::interval
                FROM (SELECT id FROM product WHERE status <> 'ARCHIVED' ORDER BY id LIMIT 12) p
                CROSS JOIN (VALUES
                    ('Jordan M.', 5, 'Comfortable from day one', 'Wore them for a full day of walking with no break-in. The cushioning holds up well.', 'TRUE', '10', 9),
                    ('Priya S.', 4, 'Great, runs a little snug', 'Love the look and the grip. I would go half a size up if you have wide feet.', 'SMALL', '8', 21),
                    ('Alex T.', 2, 'Not for me', 'The upper creased quickly and the heel slipped on me. Returned them for another style.', 'LARGE', '11', 34)
                ) AS s(author, rating, title, body, fit, size, days)
                """).update();
        if (added > 0) {
            log.info("Demo reviews: {} added (labelled as demo data)", added);
        }
    }
}
