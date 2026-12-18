package com.blockandsole.analytics;

import com.blockandsole.analytics.AnalyticsApi.Chart;
import com.blockandsole.analytics.AnalyticsApi.Dashboard;
import com.blockandsole.analytics.AnalyticsApi.Kpi;
import com.blockandsole.analytics.AnalyticsApi.LowStock;
import com.blockandsole.analytics.AnalyticsApi.Point;
import com.blockandsole.analytics.AnalyticsApi.TopProduct;
import com.blockandsole.catalog.ImageUrls;
import com.blockandsole.inventory.InventoryAdminApi.Alerts;
import com.blockandsole.inventory.InventoryAdminService;
import com.blockandsole.settings.SettingService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The admin overview (spec section 4, D46, D72). Sales figures cover a date range in the store time zone and
 * are compared with the previous period of the same length; work figures describe the store now.
 * <ul>
 *   <li><b>Net sales</b>: merchandise after discounts (before delivery and tax) of orders paid in the period,
 *       minus the merchandise share of refunds made in the period (refund × merchandise ÷ order total).</li>
 *   <li><b>Orders</b>: orders paid in the period and not cancelled; <b>average order value</b> is their
 *       merchandise after discounts ÷ their number; <b>units sold</b> are their pairs.</li>
 *   <li><b>New customers</b>: buyers (by email) whose first paid order falls in the period.</li>
 * </ul>
 */
@Service
public class DashboardService {

    static final String MONEY = "MONEY";
    static final String COUNT = "COUNT";

    private final JdbcClient jdbc;
    private final SettingService settings;
    private final InventoryAdminService inventory;
    private final ImageUrls images;
    private final Clock clock;

    DashboardService(JdbcClient jdbc, SettingService settings, InventoryAdminService inventory, ImageUrls images,
                     Clock clock) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.inventory = inventory;
        this.images = images;
        this.clock = clock;
    }

    ZoneId zone() {
        return settings.text("store.time-zone").map(ZoneId::of).orElse(ZoneId.of("America/Toronto"));
    }

    Period period(String from, String to) {
        return Period.parse(from, to, zone(), clock);
    }

    /** Sales totals for one period. */
    record Totals(BigDecimal netSales, long orders, BigDecimal keptMerchandise, long units, long newCustomers,
                  BigDecimal refunds, long refundCount) {

        BigDecimal averageOrder() {
            return orders == 0 ? null : keptMerchandise.divide(BigDecimal.valueOf(orders), 2, RoundingMode.HALF_UP);
        }
    }

    /** Merchandise share of each refund made in [:s, :e): refund × (subtotal − discount) ÷ total. */
    static final String REFUND_SHARE = """
            SELECT r.created_at AS at, round(r.amount * (o.subtotal - o.discount) / NULLIF(o.total, 0), 2) AS merch
            FROM refund r JOIN customer_order o ON o.id = r.order_id
            WHERE r.created_at >= :s AND r.created_at < :e
            """;

    @Transactional(readOnly = true)
    Totals totals(Period p) {
        return jdbc.sql("""
                        WITH paid AS (SELECT id, subtotal, discount, status FROM customer_order
                                      WHERE paid_at >= :s AND paid_at < :e AND exchange_return_id IS NULL)
                        SELECT (SELECT COALESCE(sum(subtotal - discount), 0) FROM paid)
                               - (SELECT COALESCE(sum(merch), 0) FROM (%s) rs) AS net_sales,
                               (SELECT count(*) FROM paid WHERE status <> 'CANCELLED') AS orders,
                               (SELECT COALESCE(sum(subtotal - discount), 0) FROM paid WHERE status <> 'CANCELLED') AS kept,
                               (SELECT COALESCE(sum(oi.quantity), 0) FROM order_item oi JOIN paid ON paid.id = oi.order_id
                                WHERE paid.status <> 'CANCELLED') AS units,
                               (SELECT count(*) FROM (SELECT min(paid_at) AS first FROM customer_order WHERE paid_at IS NOT NULL AND exchange_return_id IS NULL
                                                      GROUP BY lower(email)) f
                                WHERE f.first >= :s AND f.first < :e) AS new_customers,
                               (SELECT COALESCE(sum(amount), 0) FROM refund WHERE created_at >= :s AND created_at < :e) AS refunds,
                               (SELECT count(*) FROM refund WHERE created_at >= :s AND created_at < :e) AS refund_count
                        """.formatted(REFUND_SHARE))
                .param("s", p.start()).param("e", p.end())
                .query((rs, n) -> new Totals(money(rs, "net_sales"), rs.getLong("orders"), money(rs, "kept"),
                        rs.getLong("units"), rs.getLong("new_customers"), money(rs, "refunds"), rs.getLong("refund_count")))
                .single();
    }

    @Transactional(readOnly = true)
    public Dashboard dashboard(String from, String to) {
        Period p = period(from, to);
        Totals now = totals(p);
        Totals before = totals(p.previous());
        List<Kpi> sales = List.of(
                new Kpi("netSales", MONEY, now.netSales(), before.netSales()),
                new Kpi("orders", COUNT, BigDecimal.valueOf(now.orders()), BigDecimal.valueOf(before.orders())),
                new Kpi("averageOrder", MONEY, now.averageOrder(), before.averageOrder()),
                new Kpi("units", COUNT, BigDecimal.valueOf(now.units()), BigDecimal.valueOf(before.units())),
                new Kpi("newCustomers", COUNT, BigDecimal.valueOf(now.newCustomers()), BigDecimal.valueOf(before.newCustomers())));
        record Work(long toFulfil, long pickups, long returns) {
        }
        Work work = jdbc.sql("""
                        SELECT count(*) FILTER (WHERE delivery_method <> 'PICKUP' AND status IN ('CONFIRMED', 'PROCESSING', 'PACKED')) AS to_fulfil,
                               count(*) FILTER (WHERE delivery_method = 'PICKUP'
                                                AND status IN ('CONFIRMED', 'PROCESSING', 'PACKED', 'READY_FOR_PICKUP')) AS pickups,
                               (SELECT count(*) FROM return_request WHERE status IN ('REQUESTED', 'APPROVED', 'RECEIVED')) AS returns
                        FROM customer_order WHERE status IN ('CONFIRMED', 'PROCESSING', 'PACKED', 'READY_FOR_PICKUP')
                          AND NOT held_for_return
                        """)
                .query((rs, n) -> new Work(rs.getLong("to_fulfil"), rs.getLong("pickups"), rs.getLong("returns"))).single();
        Alerts alerts = inventory.alerts();
        List<Kpi> workCards = List.of(
                new Kpi("toFulfil", COUNT, BigDecimal.valueOf(work.toFulfil()), null),
                new Kpi("pickupsWaiting", COUNT, BigDecimal.valueOf(work.pickups()), null),
                new Kpi("returnsOpen", COUNT, BigDecimal.valueOf(work.returns()), null),
                new Kpi("lowStock", COUNT, BigDecimal.valueOf(alerts.low()), null),
                new Kpi("outOfStock", COUNT, BigDecimal.valueOf(alerts.out()), null));
        return new Dashboard(p.range(), sales, workCards, chart(p), topProducts(p), lowStock(alerts.threshold()),
                alerts.threshold());
    }

    /** Day bars up to 62 days, then weeks up to 26 weeks, then months. */
    static String bucket(Period p) {
        return p.days() <= 62 ? "DAY" : p.days() <= 182 ? "WEEK" : "MONTH";
    }

    static LocalDate bucketStart(LocalDate d, String bucket) {
        return switch (bucket) {
            case "WEEK" -> d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case "MONTH" -> d.withDayOfMonth(1);
            default -> d;
        };
    }

    static LocalDate nextBucket(LocalDate d, String bucket) {
        return switch (bucket) {
            case "WEEK" -> d.plusWeeks(1);
            case "MONTH" -> d.plusMonths(1);
            default -> d.plusDays(1);
        };
    }

    Chart chart(Period p) {
        String bucket = bucket(p);
        String trunc = bucket.toLowerCase(java.util.Locale.ROOT);
        Map<LocalDate, BigDecimal> sales = new HashMap<>();
        Map<LocalDate, Long> orders = new HashMap<>();
        jdbc.sql("""
                        SELECT b, sum(merch) AS merch, sum(counted) AS orders FROM (
                            SELECT date_trunc('%1$s', paid_at AT TIME ZONE :zone)::date AS b, subtotal - discount AS merch,
                                   CASE WHEN status <> 'CANCELLED' THEN 1 ELSE 0 END AS counted
                            FROM customer_order WHERE paid_at >= :s AND paid_at < :e AND exchange_return_id IS NULL
                            UNION ALL
                            SELECT date_trunc('%1$s', at AT TIME ZONE :zone)::date, -COALESCE(merch, 0), 0 FROM (%2$s) rs
                        ) x GROUP BY b
                        """.formatted(trunc, REFUND_SHARE))
                .param("zone", p.zone().getId()).param("s", p.start()).param("e", p.end())
                .query((rs, n) -> {
                    LocalDate b = rs.getObject("b", LocalDate.class);
                    sales.put(b, money(rs, "merch"));
                    orders.put(b, rs.getLong("orders"));
                    return b;
                })
                .list();
        List<Point> points = new ArrayList<>();
        for (LocalDate d = bucketStart(p.from(), bucket); !d.isAfter(p.to()); d = nextBucket(d, bucket)) {
            points.add(new Point(d, sales.getOrDefault(d, BigDecimal.ZERO.setScale(2)), orders.getOrDefault(d, 0L)));
        }
        return new Chart(bucket, points);
    }

    /** The primary photo of a product (first colourway first), as columns img_provider, img_key, img_url, img_width. */
    static final String PRODUCT_IMAGE = """
            LEFT JOIN LATERAL (
                SELECT pi.storage_provider AS img_provider, pi.storage_key AS img_key, pi.url AS img_url, pi.width AS img_width
                FROM product_image pi JOIN colourway c2 ON c2.id = pi.colourway_id
                WHERE c2.product_id = p.id
                ORDER BY pi.is_primary DESC, c2.position, pi.position, pi.id LIMIT 1) img ON TRUE
            """;

    String image(ResultSet rs) throws SQLException {
        String key = rs.getString("img_key");
        return key == null ? null : images.thumbnail(rs.getString("img_provider"), key, rs.getString("img_url"),
                (Integer) rs.getObject("img_width"));
    }

    List<TopProduct> topProducts(Period p) {
        return jdbc.sql("""
                        SELECT p.id, p.name, b.name AS brand, sum(oi.quantity) AS units, sum(oi.line_total) AS sales,
                               img.img_provider, img.img_key, img.img_url, img.img_width
                        FROM order_item oi
                        JOIN customer_order o ON o.id = oi.order_id
                        JOIN product_variant pv ON pv.id = oi.variant_id
                        JOIN colourway c ON c.id = pv.colourway_id
                        JOIN product p ON p.id = c.product_id
                        JOIN brand b ON b.id = p.brand_id
                        %s
                        WHERE o.paid_at >= :s AND o.paid_at < :e AND o.status <> 'CANCELLED' AND o.exchange_return_id IS NULL
                        GROUP BY p.id, b.name, img.img_provider, img.img_key, img.img_url, img.img_width
                        ORDER BY units DESC, sales DESC, p.name LIMIT 5
                        """.formatted(PRODUCT_IMAGE))
                .param("s", p.start()).param("e", p.end())
                .query((rs, n) -> new TopProduct(rs.getLong("id"), rs.getString("name"), rs.getString("brand"), image(rs),
                        rs.getLong("units"), money(rs, "sales")))
                .list();
    }

    /** Sellable sizes at or below the low-stock level, fewest first (sold-out sizes included). */
    List<LowStock> lowStock(int threshold) {
        return jdbc.sql("""
                        SELECT p.id, p.name, b.name AS brand, pv.size_label, pv.sku,
                               COALESCE(sum(i.on_hand - i.reserved) FILTER (WHERE l.active), 0) AS available,
                               img.img_provider, img.img_key, img.img_url, img.img_width
                        FROM product_variant pv
                        JOIN colourway c ON c.id = pv.colourway_id
                        JOIN product p ON p.id = c.product_id
                        JOIN brand b ON b.id = p.brand_id
                        LEFT JOIN inventory i ON i.variant_id = pv.id
                        LEFT JOIN location l ON l.id = i.location_id
                        %s
                        WHERE p.status IN ('ACTIVE', 'COMING_SOON') AND pv.active AND c.active
                        GROUP BY pv.id, p.id, b.name, img.img_provider, img.img_key, img.img_url, img.img_width
                        HAVING COALESCE(sum(i.on_hand - i.reserved) FILTER (WHERE l.active), 0) <= :threshold
                        ORDER BY available, p.name, pv.size_sort LIMIT 6
                        """.formatted(PRODUCT_IMAGE))
                .param("threshold", threshold)
                .query((rs, n) -> new LowStock(rs.getLong("id"), rs.getString("name"), rs.getString("brand"),
                        rs.getString("size_label"), rs.getString("sku"), rs.getInt("available"), image(rs)))
                .list();
    }

    static BigDecimal money(ResultSet rs, String column) throws SQLException {
        BigDecimal v = rs.getBigDecimal(column);
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }
}
