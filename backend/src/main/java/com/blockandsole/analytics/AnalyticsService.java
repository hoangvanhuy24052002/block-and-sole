package com.blockandsole.analytics;

import com.blockandsole.analytics.AnalyticsApi.Column;
import com.blockandsole.analytics.AnalyticsApi.Report;
import com.blockandsole.analytics.AnalyticsApi.ReportInfo;
import com.blockandsole.shared.csv.Csv;
import com.blockandsole.shared.error.ApiException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sales reports (spec section 15, D72) as tables that the page shows and the CSV export writes. Dates are in the
 * store time zone. "Item sales" are order lines after discounts of orders paid in the period and not cancelled;
 * refunds are by amount, so they appear in the sales and refunds reports but are not split by product.
 */
@Service
public class AnalyticsService {

    static final List<ReportInfo> REPORTS = List.of(
            new ReportInfo("sales", "Sales over time", true),
            new ReportInfo("products", "Sales by product", false),
            new ReportInfo("brands", "Sales by brand", false),
            new ReportInfo("categories", "Sales by category", false),
            new ReportInfo("sizes", "Top sizes", false),
            new ReportInfo("customers", "New and returning customers", false),
            new ReportInfo("discounts", "Discount use", false),
            new ReportInfo("refunds", "Refunds", false),
            new ReportInfo("returns", "Returns and exchanges", false),
            new ReportInfo("inventory", "Inventory turnover", false),
            new ReportInfo("gift-cards", "Gift cards", false),
            new ReportInfo("campaigns", "Email campaigns", false));
    static final Set<String> GROUPS = Set.of("day", "week", "month", "year");

    private final JdbcClient jdbc;
    private final DashboardService dashboard;

    AnalyticsService(JdbcClient jdbc, DashboardService dashboard) {
        this.jdbc = jdbc;
        this.dashboard = dashboard;
    }

    public List<ReportInfo> reports() {
        return REPORTS;
    }

    @Transactional(readOnly = true)
    public Report report(String key, String from, String to, String groupBy) {
        Period p = dashboard.period(from, to);
        return switch (key) {
            case "sales" -> sales(p, groupBy != null && GROUPS.contains(groupBy) ? groupBy : "day");
            case "products" -> products(p);
            case "brands" -> byGroup(p, "brands", "brand", "Brand", "oi.brand_name", "");
            case "categories" -> byGroup(p, "categories", "category", "Category", "COALESCE(cat.name, 'No category')", """
                    LEFT JOIN product_variant pv ON pv.id = oi.variant_id
                    LEFT JOIN colourway c ON c.id = pv.colourway_id
                    LEFT JOIN LATERAL (SELECT k.name FROM product_category pc JOIN category k ON k.id = pc.category_id
                                       WHERE pc.product_id = c.product_id ORDER BY k.parent_id NULLS FIRST, k.position, k.id
                                       LIMIT 1) cat ON TRUE
                    """);
            case "sizes" -> sizes(p);
            case "customers" -> customers(p);
            case "discounts" -> discounts(p);
            case "refunds" -> refunds(p);
            case "returns" -> returns(p);
            case "inventory" -> inventory(p);
            case "gift-cards" -> giftCards(p);
            case "campaigns" -> campaigns(p);
            default -> throw ApiException.notFound("Report");
        };
    }

    static String title(String key) {
        return REPORTS.stream().filter(r -> r.key().equals(key)).map(ReportInfo::title).findFirst().orElse(key);
    }

    private Report report(String key, Period p, String groupBy, List<Column> columns, List<Map<String, Object>> rows,
                          Map<String, Object> totals, List<String> notes) {
        return new Report(key, title(key), p.range(), groupBy, columns, rows, totals, notes);
    }

    // --- sales over time --------------------------------------------------------------------------

    private Report sales(Period p, String groupBy) {
        List<Column> columns = List.of(new Column("period", "Period starting", "DATE"), new Column("orders", "Orders", "COUNT"),
                new Column("units", "Units", "COUNT"), new Column("gross", "Gross sales", "MONEY"),
                new Column("discounts", "Discounts", "MONEY"), new Column("refunds", "Refunds", "MONEY"),
                new Column("net", "Net sales", "MONEY"), new Column("delivery", "Delivery", "MONEY"),
                new Column("tax", "Tax", "MONEY"), new Column("aov", "Average order value", "MONEY"));
        Map<LocalDate, Map<String, Object>> byStart = new LinkedHashMap<>();
        jdbc.sql("""
                        WITH paid AS (
                            SELECT o.*, date_trunc(:g, o.paid_at AT TIME ZONE :zone)::date AS b,
                                   (SELECT COALESCE(sum(quantity), 0) FROM order_item WHERE order_id = o.id) AS units
                            FROM customer_order o WHERE o.paid_at >= :s AND o.paid_at < :e AND o.exchange_return_id IS NULL),
                        refunds AS (
                            SELECT date_trunc(:g, at AT TIME ZONE :zone)::date AS b, COALESCE(merch, 0) AS merch FROM (%s) rs)
                        SELECT b,
                               sum(orders) AS orders, sum(units) AS units, sum(gross) AS gross, sum(discounts) AS discounts,
                               sum(refunds) AS refunds, sum(delivery) AS delivery, sum(tax) AS tax, sum(kept) AS kept
                        FROM (
                            SELECT b, CASE WHEN status <> 'CANCELLED' THEN 1 ELSE 0 END AS orders,
                                   CASE WHEN status <> 'CANCELLED' THEN units ELSE 0 END AS units,
                                   subtotal AS gross, discount AS discounts, 0 AS refunds, shipping AS delivery, tax,
                                   CASE WHEN status <> 'CANCELLED' THEN subtotal - discount ELSE 0 END AS kept
                            FROM paid
                            UNION ALL
                            SELECT b, 0, 0, 0, 0, merch, 0, 0, 0 FROM refunds
                        ) x GROUP BY b ORDER BY b
                        """.formatted(DashboardService.REFUND_SHARE))
                .param("g", groupBy).param("zone", p.zone().getId()).param("s", p.start()).param("e", p.end())
                .query((rs, n) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    LocalDate b = rs.getObject("b", LocalDate.class);
                    row.put("period", b);
                    long orders = rs.getLong("orders");
                    row.put("orders", orders);
                    row.put("units", rs.getLong("units"));
                    BigDecimal gross = money(rs, "gross");
                    BigDecimal discounts = money(rs, "discounts");
                    BigDecimal refunds = money(rs, "refunds");
                    row.put("gross", gross);
                    row.put("discounts", discounts);
                    row.put("refunds", refunds);
                    row.put("net", gross.subtract(discounts).subtract(refunds));
                    row.put("delivery", money(rs, "delivery"));
                    row.put("tax", money(rs, "tax"));
                    row.put("aov", orders == 0 ? null : money(rs, "kept").divide(BigDecimal.valueOf(orders), 2, RoundingMode.HALF_UP));
                    row.put("_kept", money(rs, "kept"));
                    byStart.put(b, row);
                    return row;
                })
                .list();
        // Every period in the range appears, with zeros where nothing sold.
        List<Map<String, Object>> rows = new ArrayList<>();
        LocalDate first = switch (groupBy) {
            case "week" -> DashboardService.bucketStart(p.from(), "WEEK");
            case "month" -> p.from().withDayOfMonth(1);
            case "year" -> p.from().withDayOfYear(1);
            default -> p.from();
        };
        for (LocalDate d = first; !d.isAfter(p.to()); d = next(d, groupBy)) {
            rows.add(byStart.getOrDefault(d, emptySalesRow(d)));
        }
        Map<String, Object> totals = sum(rows, List.of("orders", "units", "gross", "discounts", "refunds", "net", "delivery", "tax", "_kept"));
        long orders = (Long) totals.get("orders");
        totals.put("aov", orders == 0 ? null : ((BigDecimal) totals.get("_kept")).divide(BigDecimal.valueOf(orders), 2, RoundingMode.HALF_UP));
        totals.remove("_kept");
        rows.forEach(r -> r.remove("_kept"));
        return report("sales", p, groupBy, columns, rows, totals, List.of(
                "Gross sales and discounts: merchandise of orders paid in the period, before delivery and tax.",
                "Refunds: the merchandise share of refunds made in the period (refund × merchandise ÷ order total).",
                "Net sales = gross sales − discounts − refunds. Orders, units and average order value leave out cancelled orders."));
    }

    private static Map<String, Object> emptySalesRow(LocalDate d) {
        Map<String, Object> row = new LinkedHashMap<>();
        BigDecimal zero = BigDecimal.ZERO.setScale(2);
        row.put("period", d);
        row.put("orders", 0L);
        row.put("units", 0L);
        for (String k : List.of("gross", "discounts", "refunds", "net", "delivery", "tax")) {
            row.put(k, zero);
        }
        row.put("aov", null);
        row.put("_kept", zero);
        return row;
    }

    private static LocalDate next(LocalDate d, String groupBy) {
        return switch (groupBy) {
            case "week" -> d.plusWeeks(1);
            case "month" -> d.plusMonths(1);
            case "year" -> d.plusYears(1);
            default -> d.plusDays(1);
        };
    }

    // --- item sales by product, brand, category, size -----------------------------------------------

    private static final String ITEMS = """
            FROM order_item oi JOIN customer_order o ON o.id = oi.order_id
            %s
            WHERE o.paid_at >= :s AND o.paid_at < :e AND o.status <> 'CANCELLED' AND o.exchange_return_id IS NULL
            """;

    private Report products(Period p) {
        List<Column> columns = List.of(new Column("product", "Product", "TEXT"), new Column("brand", "Brand", "TEXT"),
                new Column("units", "Units", "COUNT"), new Column("sales", "Item sales", "MONEY"),
                new Column("share", "Share of item sales", "PERCENT"));
        List<Map<String, Object>> rows = jdbc.sql("SELECT oi.product_name, oi.brand_name, sum(oi.quantity) AS units, "
                        + "sum(oi.line_total) AS sales " + ITEMS.formatted("")
                        + " GROUP BY oi.product_name, oi.brand_name ORDER BY sales DESC, units DESC, oi.product_name LIMIT 500")
                .param("s", p.start()).param("e", p.end())
                .query((rs, n) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("product", rs.getString("product_name"));
                    row.put("brand", rs.getString("brand_name"));
                    row.put("units", rs.getLong("units"));
                    row.put("sales", money(rs, "sales"));
                    return row;
                })
                .list();
        shares(rows, "sales");
        return report("products", p, null, columns, rows, sum(rows, List.of("units", "sales")), List.of(
                "Item sales: order lines after discounts, before delivery and tax, for orders paid in the period and not cancelled.",
                "Products are grouped by the name on the order, so renamed products appear under each name. At most 500 rows."));
    }

    private Report byGroup(Period p, String key, String column, String label, String groupSql, String joins) {
        List<Column> columns = List.of(new Column(column, label, "TEXT"), new Column("units", "Units", "COUNT"),
                new Column("sales", "Item sales", "MONEY"), new Column("share", "Share of item sales", "PERCENT"));
        List<Map<String, Object>> rows = jdbc.sql("SELECT " + groupSql + " AS name, sum(oi.quantity) AS units, sum(oi.line_total) AS sales "
                        + ITEMS.formatted(joins) + " GROUP BY 1 ORDER BY sales DESC, units DESC, 1")
                .param("s", p.start()).param("e", p.end())
                .query((rs, n) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put(column, rs.getString("name"));
                    row.put("units", rs.getLong("units"));
                    row.put("sales", money(rs, "sales"));
                    return row;
                })
                .list();
        shares(rows, "sales");
        List<String> notes = new ArrayList<>();
        notes.add("Item sales: order lines after discounts, before delivery and tax, for orders paid in the period and not cancelled.");
        if ("categories".equals(key)) {
            notes.add("A product in several categories counts once, under its top-level category (or its first one).");
        }
        return report(key, p, null, columns, rows, sum(rows, List.of("units", "sales")), notes);
    }

    private Report sizes(Period p) {
        List<Column> columns = List.of(new Column("size", "Size", "TEXT"), new Column("units", "Units", "COUNT"),
                new Column("share", "Share of units", "PERCENT"));
        List<Map<String, Object>> rows = jdbc.sql("SELECT oi.size_label, sum(oi.quantity) AS units " + ITEMS.formatted("")
                        + " GROUP BY oi.size_label ORDER BY units DESC, oi.size_label")
                .param("s", p.start()).param("e", p.end())
                .query((rs, n) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("size", rs.getString("size_label"));
                    row.put("units", rs.getLong("units"));
                    return row;
                })
                .list();
        shares(rows, "units");
        return report("sizes", p, null, columns, rows, sum(rows, List.of("units")),
                List.of("Pairs sold by the size label on the order (for example \"M 10\"), most sold first."));
    }

    // --- customers ------------------------------------------------------------------------------------

    private Report customers(Period p) {
        List<Column> columns = List.of(new Column("type", "Customers", "TEXT"), new Column("customers", "Buyers", "COUNT"),
                new Column("orders", "Orders", "COUNT"), new Column("sales", "Sales", "MONEY"),
                new Column("aov", "Average order value", "MONEY"));
        List<Map<String, Object>> rows = jdbc.sql("""
                        WITH firsts AS (SELECT lower(email) AS buyer, min(paid_at) AS first FROM customer_order
                                        WHERE paid_at IS NOT NULL AND exchange_return_id IS NULL GROUP BY lower(email)),
                        paid AS (SELECT lower(o.email) AS buyer, o.subtotal - o.discount AS merch FROM customer_order o
                                 WHERE o.paid_at >= :s AND o.paid_at < :e AND o.status <> 'CANCELLED' AND o.exchange_return_id IS NULL)
                        SELECT CASE WHEN f.first >= :s THEN 'New' ELSE 'Returning' END AS type,
                               count(DISTINCT paid.buyer) AS customers, count(*) AS orders, sum(paid.merch) AS sales
                        FROM paid JOIN firsts f ON f.buyer = paid.buyer
                        GROUP BY 1 ORDER BY 1
                        """)
                .param("s", p.start()).param("e", p.end())
                .query((rs, n) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    long orders = rs.getLong("orders");
                    row.put("type", rs.getString("type"));
                    row.put("customers", rs.getLong("customers"));
                    row.put("orders", orders);
                    row.put("sales", money(rs, "sales"));
                    row.put("aov", orders == 0 ? null : money(rs, "sales").divide(BigDecimal.valueOf(orders), 2, RoundingMode.HALF_UP));
                    return row;
                })
                .list();
        Map<String, Object> totals = sum(rows, List.of("customers", "orders", "sales"));
        long orders = (Long) totals.get("orders");
        totals.put("aov", orders == 0 ? null : ((BigDecimal) totals.get("sales")).divide(BigDecimal.valueOf(orders), 2, RoundingMode.HALF_UP));
        return report("customers", p, null, columns, rows, totals, List.of(
                "Buyers are told apart by email address, so guest and account orders with the same email count as one buyer.",
                "New: the buyer's first paid order is in the period. Returning: they had paid for an order before.",
                "Sales: merchandise after discounts, before delivery and tax; cancelled orders are left out."));
    }

    // --- discounts --------------------------------------------------------------------------------

    private Report discounts(Period p) {
        List<Column> columns = List.of(new Column("type", "Type", "TEXT"), new Column("name", "Offer", "TEXT"),
                new Column("orders", "Orders", "COUNT"), new Column("discount", "Discount given", "MONEY"),
                new Column("sales", "Sales after discount", "MONEY"));
        List<Map<String, Object>> rows = jdbc.sql("""
                        WITH paid AS (SELECT * FROM customer_order WHERE paid_at >= :s AND paid_at < :e AND status <> 'CANCELLED' AND exchange_return_id IS NULL)
                        SELECT 'Promotion' AS type, promotion_name AS name, count(*) AS orders, sum(promotion_discount) AS discount,
                               sum(subtotal - discount) AS sales
                        FROM paid WHERE promotion_name IS NOT NULL GROUP BY promotion_name
                        UNION ALL
                        SELECT 'Code', coupon_code, count(*), sum(discount - promotion_discount - reward_discount),
                               sum(subtotal - discount)
                        FROM paid WHERE coupon_code IS NOT NULL GROUP BY coupon_code
                        UNION ALL
                        SELECT 'Rewards', 'Points used', count(*), sum(reward_discount), sum(subtotal - discount)
                        FROM paid WHERE reward_discount > 0 HAVING count(*) > 0
                        ORDER BY discount DESC, name
                        """)
                .param("s", p.start()).param("e", p.end())
                .query((rs, n) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("type", rs.getString("type"));
                    row.put("name", rs.getString("name"));
                    row.put("orders", rs.getLong("orders"));
                    row.put("discount", money(rs, "discount"));
                    row.put("sales", money(rs, "sales"));
                    return row;
                })
                .list();
        record Use(long all, long discounted) {
        }
        Use use = jdbc.sql("""
                        SELECT count(*) AS all_orders, count(*) FILTER (WHERE discount > 0) AS discounted FROM customer_order
                        WHERE paid_at >= :s AND paid_at < :e AND status <> 'CANCELLED' AND exchange_return_id IS NULL
                        """)
                .param("s", p.start()).param("e", p.end())
                .query((rs, n) -> new Use(rs.getLong("all_orders"), rs.getLong("discounted"))).single();
        Map<String, Object> totals = sum(rows, List.of("discount"));
        String rate = use.all() == 0 ? "not available" : percent(BigDecimal.valueOf(use.discounted()), BigDecimal.valueOf(use.all())) + "%";
        return report("discounts", p, null, columns, rows, totals, List.of(
                use.discounted() + " of " + use.all() + " orders had a discount (" + rate + ").",
                "An order with a promotion, a code and points appears on each of those rows, each with its own discount.",
                "Free delivery offers lower the delivery price, so they are not in the discount amounts."));
    }

    // --- refunds ----------------------------------------------------------------------------------

    static final Map<String, String> REASONS = Map.of("PRICE_ADJUSTMENT", "Price adjustment", "DAMAGED", "Damaged item",
            "LATE_DELIVERY", "Late delivery", "MISSING_ITEM", "Missing item", "GOODWILL", "Goodwill", "OTHER", "Other",
            "CANCELLED", "Order cancelled", "RETURN", "Returned items", "ITEM_CANCELLED", "Cancelled items");

    private Report refunds(Period p) {
        List<Column> columns = List.of(new Column("reason", "Reason", "TEXT"), new Column("refunds", "Refunds", "COUNT"),
                new Column("amount", "Amount", "MONEY"), new Column("giftCard", "To gift cards", "MONEY"));
        List<Map<String, Object>> rows = jdbc.sql("""
                        SELECT reason, count(*) AS refunds, sum(amount) AS amount, sum(gift_card_amount) AS gift
                        FROM refund WHERE created_at >= :s AND created_at < :e GROUP BY reason ORDER BY amount DESC
                        """)
                .param("s", p.start()).param("e", p.end())
                .query((rs, n) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("reason", REASONS.getOrDefault(rs.getString("reason"), rs.getString("reason")));
                    row.put("refunds", rs.getLong("refunds"));
                    row.put("amount", money(rs, "amount"));
                    row.put("giftCard", money(rs, "gift"));
                    return row;
                })
                .list();
        Map<String, Object> totals = sum(rows, List.of("refunds", "amount", "giftCard"));
        BigDecimal paid = jdbc.sql("SELECT COALESCE(sum(total), 0) FROM customer_order WHERE paid_at >= :s AND paid_at < :e")
                .param("s", p.start()).param("e", p.end()).query(BigDecimal.class).single();
        String rate = paid.signum() == 0 ? "not available" : percent((BigDecimal) totals.get("amount"), paid) + "%";
        return report("refunds", p, null, columns, rows, totals, List.of(
                "Refunds made in the period, by reason, including tax and delivery.",
                "Refund rate: refunds made in the period ÷ totals of orders paid in the period = " + rate + "."));
    }

    // --- returns ----------------------------------------------------------------------------------

    static final Map<String, String> RETURN_REASONS = Map.of("TOO_SMALL", "Too small", "TOO_BIG", "Too big",
            "CHANGED_MIND", "Changed mind", "NOT_AS_DESCRIBED", "Not as described", "DAMAGED", "Damaged or faulty",
            "WRONG_ITEM", "Wrong item sent", "OTHER", "Other");

    private Report returns(Period p) {
        List<Column> columns = List.of(new Column("reason", "Reason", "TEXT"), new Column("returns", "Returns", "COUNT"),
                new Column("exchanges", "Exchanges", "COUNT"), new Column("units", "Units", "COUNT"),
                new Column("rejected", "Rejected", "COUNT"), new Column("refunded", "Refunded", "MONEY"));
        List<Map<String, Object>> rows = jdbc.sql("""
                        SELECT r.reason,
                               count(*) FILTER (WHERE r.type = 'RETURN') AS returns,
                               count(*) FILTER (WHERE r.type = 'EXCHANGE') AS exchanges,
                               COALESCE(sum(u.units) FILTER (WHERE r.status <> 'REJECTED'), 0) AS units,
                               count(*) FILTER (WHERE r.status = 'REJECTED') AS rejected,
                               COALESCE(sum(r.refund_amount), 0) AS refunded
                        FROM return_request r
                        JOIN LATERAL (SELECT sum(quantity) AS units FROM return_item WHERE return_id = r.id) u ON TRUE
                        WHERE r.created_at >= :s AND r.created_at < :e
                        GROUP BY r.reason ORDER BY units DESC, r.reason
                        """)
                .param("s", p.start()).param("e", p.end())
                .query((rs, n) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("reason", RETURN_REASONS.getOrDefault(rs.getString("reason"), rs.getString("reason")));
                    row.put("returns", rs.getLong("returns"));
                    row.put("exchanges", rs.getLong("exchanges"));
                    row.put("units", rs.getLong("units"));
                    row.put("rejected", rs.getLong("rejected"));
                    row.put("refunded", money(rs, "refunded"));
                    return row;
                })
                .list();
        Map<String, Object> totals = sum(rows, List.of("returns", "exchanges", "units", "rejected", "refunded"));
        long sold = jdbc.sql("""
                        SELECT COALESCE(sum(oi.quantity - oi.cancelled_quantity), 0) FROM order_item oi
                        JOIN customer_order o ON o.id = oi.order_id
                        WHERE o.paid_at >= :s AND o.paid_at < :e AND o.status <> 'CANCELLED' AND o.exchange_return_id IS NULL
                        """)
                .param("s", p.start()).param("e", p.end()).query(Long.class).single();
        String rate = sold == 0 ? "not available"
                : percent(BigDecimal.valueOf((Long) totals.get("units")), BigDecimal.valueOf(sold)) + "%";
        return report("returns", p, null, columns, rows, totals, List.of(
                "Return and exchange requests made in the period, by the reason the customer gave.",
                "Units: units in requests that were not rejected. Refunded: what completed returns paid back, delivery included.",
                "Return rate: units in requests made in the period that were not rejected ÷ units sold in the period = " + rate + ".",
                "Exchange replacements are free orders and are left out of sales, orders and units."));
    }

    // --- inventory turnover --------------------------------------------------------------------------

    private Report inventory(Period p) {
        List<Column> columns = List.of(new Column("category", "Category", "TEXT"), new Column("sold", "Units sold", "COUNT"),
                new Column("opening", "On hand at start", "COUNT"), new Column("closing", "On hand at end", "COUNT"),
                new Column("turnover", "Turnover", "DECIMAL"));
        List<Map<String, Object>> rows = jdbc.sql("""
                        WITH v AS (
                            SELECT pv.id, COALESCE(cat.name, 'No category') AS category FROM product_variant pv
                            JOIN colourway c ON c.id = pv.colourway_id
                            LEFT JOIN LATERAL (SELECT k.name FROM product_category pc JOIN category k ON k.id = pc.category_id
                                               WHERE pc.product_id = c.product_id ORDER BY k.parent_id NULLS FIRST, k.position, k.id
                                               LIMIT 1) cat ON TRUE)
                        SELECT v.category,
                               COALESCE(sum(m.on_hand_change) FILTER (WHERE m.reason = 'SOLD' AND m.created_at >= :s AND m.created_at < :e), 0) AS sold,
                               COALESCE(sum(m.on_hand_change) FILTER (WHERE m.created_at < :s), 0) AS opening,
                               COALESCE(sum(m.on_hand_change) FILTER (WHERE m.created_at < :e), 0) AS closing
                        FROM v JOIN stock_movement m ON m.variant_id = v.id
                        GROUP BY v.category ORDER BY v.category
                        """)
                .param("s", p.start()).param("e", p.end())
                .query((rs, n) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    long sold = -rs.getLong("sold");
                    long opening = rs.getLong("opening");
                    long closing = rs.getLong("closing");
                    row.put("category", rs.getString("category"));
                    row.put("sold", sold);
                    row.put("opening", opening);
                    row.put("closing", closing);
                    row.put("turnover", turnover(sold, opening, closing));
                    return row;
                })
                .list();
        Map<String, Object> totals = sum(rows, List.of("sold", "opening", "closing"));
        totals.put("turnover", turnover((Long) totals.get("sold"), (Long) totals.get("opening"), (Long) totals.get("closing")));
        return report("inventory", p, null, columns, rows, totals, List.of(
                "Worked out from the stock movement history at every location: units sold ÷ the average of units on hand "
                        + "at the start and at the end of the period.",
                "Higher means stock sells through faster. \"Not available\" when there was no stock on hand."));
    }

    private static BigDecimal turnover(long sold, long opening, long closing) {
        BigDecimal average = BigDecimal.valueOf(opening + closing).divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
        return average.signum() <= 0 ? null : BigDecimal.valueOf(sold).divide(average, 2, RoundingMode.HALF_UP);
    }

    // --- gift cards -------------------------------------------------------------------------------

    /** Campaigns that started sending in the period, with the results defined in D105. */
    private Report campaigns(Period p) {
        List<Column> columns = List.of(new Column("campaign", "Campaign", "TEXT"), new Column("started", "Started", "DATE"),
                new Column("recipients", "Recipients", "COUNT"), new Column("sent", "Sent", "COUNT"),
                new Column("unsubscribed", "Unsubscribed", "COUNT"), new Column("clickers", "People who clicked", "COUNT"),
                new Column("clicks", "Clicks", "COUNT"), new Column("orders", "Orders within 7 days", "COUNT"),
                new Column("sales", "Merchandise sales", "MONEY"));
        List<Map<String, Object>> rows = jdbc.sql("""
                        SELECT c.name, c.started_at,
                               (SELECT count(*) FROM campaign_recipient r WHERE r.campaign_id = c.id) AS recipients,
                               (SELECT count(*) FROM campaign_recipient r JOIN outbox_message m ON m.id = r.outbox_message_id
                                WHERE r.campaign_id = c.id AND m.status = 'SENT') AS sent,
                               (SELECT count(DISTINCT e.subscriber_id) FROM consent_event e
                                WHERE e.campaign_id = c.id AND e.action = 'WITHDRAWN') AS unsubscribed,
                               (SELECT count(*) FROM campaign_recipient r WHERE r.campaign_id = c.id AND r.first_click_at IS NOT NULL) AS clickers,
                               (SELECT COALESCE(sum(r.clicks), 0) FROM campaign_recipient r WHERE r.campaign_id = c.id) AS clicks,
                               w.orders, w.sales
                        FROM campaign c
                        CROSS JOIN LATERAL (
                            SELECT count(*) AS orders, COALESCE(sum(o.subtotal - o.discount), 0) AS sales FROM customer_order o
                            WHERE o.paid_at IS NOT NULL AND o.status <> 'CANCELLED' AND o.id IN (
                                SELECT o2.id FROM campaign_recipient r JOIN subscriber s ON s.id = r.subscriber_id
                                JOIN customer_order o2 ON (o2.user_id = s.user_id
                                     OR (o2.user_id IS NULL AND s.user_id IS NULL AND lower(o2.email) = s.email))
                                WHERE r.campaign_id = c.id AND r.first_click_at IS NOT NULL
                                  AND o2.paid_at >= r.first_click_at AND o2.paid_at < r.first_click_at + INTERVAL '7 days')) w
                        WHERE c.started_at >= :s AND c.started_at < :e
                        ORDER BY c.started_at, c.id
                        """)
                .param("s", p.start()).param("e", p.end())
                .query((rs, n) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("campaign", rs.getString("name"));
                    row.put("started", rs.getTimestamp("started_at").toInstant().atZone(dashboard.zone()).toLocalDate().toString());
                    for (String k : List.of("recipients", "sent", "unsubscribed", "clickers", "clicks", "orders")) {
                        row.put(k, rs.getLong(k));
                    }
                    row.put("sales", rs.getBigDecimal("sales").setScale(2, RoundingMode.HALF_UP));
                    return row;
                })
                .list();
        return report("campaigns", p, null, columns, rows,
                sum(rows, List.of("recipients", "sent", "unsubscribed", "clickers", "clicks", "orders", "sales")), List.of(
                "Campaigns that started sending in these dates. There is no open tracking: emails carry no tracking pixel.",
                "Clicks go through our own short link. People who clicked: recipients who followed at least one link.",
                "Orders within 7 days: paid orders that were not cancelled, on the same account or email, placed within "
                        + "7 days of that person's first click. Merchandise sales: their subtotal minus discounts."));
    }

    private Report giftCards(Period p) {
        List<Column> columns = List.of(new Column("item", "Item", "TEXT"), new Column("count", "Count", "COUNT"),
                new Column("amount", "Amount", "MONEY"));
        record Line(String item, long count, BigDecimal amount) {
        }
        List<Line> lines = new ArrayList<>();
        lines.add(jdbc.sql("""
                        SELECT count(*), COALESCE(sum(amount), 0) FROM gift_card_purchase WHERE paid_at >= :s AND paid_at < :e
                        """).param("s", p.start()).param("e", p.end())
                .query((rs, n) -> new Line("Sold online", rs.getLong(1), rs.getBigDecimal(2))).single());
        lines.add(jdbc.sql("""
                        SELECT count(*), COALESCE(sum(initial_amount), 0) FROM gift_card
                        WHERE source = 'ADMIN' AND created_at >= :s AND created_at < :e
                        """).param("s", p.start()).param("e", p.end())
                .query((rs, n) -> new Line("Issued by staff", rs.getLong(1), rs.getBigDecimal(2))).single());
        lines.add(jdbc.sql("""
                        SELECT count(DISTINCT t.order_id), COALESCE(-sum(t.amount), 0) FROM gift_card_transaction t
                        JOIN customer_order o ON o.id = t.order_id
                        WHERE t.kind IN ('REDEEM', 'RELEASE') AND o.paid_at >= :s AND o.paid_at < :e
                        """).param("s", p.start()).param("e", p.end())
                .query((rs, n) -> new Line("Spent on paid orders", rs.getLong(1), rs.getBigDecimal(2))).single());
        lines.add(jdbc.sql("""
                        SELECT count(*), COALESCE(sum(amount), 0) FROM gift_card_transaction
                        WHERE kind = 'REFUND' AND created_at >= :s AND created_at < :e
                        """).param("s", p.start()).param("e", p.end())
                .query((rs, n) -> new Line("Refunded to gift cards", rs.getLong(1), rs.getBigDecimal(2))).single());
        lines.add(jdbc.sql("SELECT count(*) FILTER (WHERE balance > 0 AND status = 'ACTIVE'), COALESCE(sum(balance), 0) FROM gift_card")
                .query((rs, n) -> new Line("Balance still on cards today", rs.getLong(1), rs.getBigDecimal(2))).single());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Line l : lines) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("item", l.item());
            row.put("count", l.count());
            row.put("amount", l.amount().setScale(2, RoundingMode.HALF_UP));
            rows.add(row);
        }
        return report("gift-cards", p, null, columns, rows, Map.of(), List.of(
                "Gift cards are a way to pay, not a sale: selling one adds to what the store owes, and spending one is "
                        + "counted in sales when the order is paid.",
                "The balance still on cards (including disabled cards) is today's figure, whatever the dates."));
    }

    // --- helpers ----------------------------------------------------------------------------------

    private static void shares(List<Map<String, Object>> rows, String column) {
        BigDecimal total = BigDecimal.ZERO;
        for (Map<String, Object> r : rows) {
            total = total.add(number(r.get(column)));
        }
        for (Map<String, Object> r : rows) {
            r.put("share", total.signum() == 0 ? null : percent(number(r.get(column)), total));
        }
    }

    private static BigDecimal number(Object value) {
        return value instanceof BigDecimal b ? b : BigDecimal.valueOf(((Number) value).longValue());
    }

    static BigDecimal percent(BigDecimal part, BigDecimal whole) {
        return part.multiply(BigDecimal.valueOf(100)).divide(whole, 1, RoundingMode.HALF_UP);
    }

    /** Columns that hold whole numbers; every other summed column holds money. */
    static final Set<String> COUNT_KEYS = Set.of("orders", "units", "customers", "refunds", "sold", "opening", "closing", "count",
            "returns", "exchanges", "rejected", "recipients", "sent", "unsubscribed", "clickers", "clicks");

    private static Map<String, Object> sum(List<Map<String, Object>> rows, List<String> keys) {
        Map<String, Object> totals = new LinkedHashMap<>();
        for (String k : keys) {
            if (!COUNT_KEYS.contains(k)) {
                BigDecimal t = BigDecimal.ZERO.setScale(2);
                for (Map<String, Object> r : rows) {
                    t = t.add((BigDecimal) r.get(k));
                }
                totals.put(k, t);
            } else {
                long t = 0;
                for (Map<String, Object> r : rows) {
                    t += ((Number) r.get(k)).longValue();
                }
                totals.put(k, t);
            }
        }
        return totals;
    }

    static BigDecimal money(ResultSet rs, String column) throws SQLException {
        return DashboardService.money(rs, column);
    }

    /** The report as CSV with the formula guard ({@link Csv}); empty cells where a value is not available. */
    public String csv(Report report) {
        StringBuilder out = new StringBuilder();
        out.append('﻿');
        Csv.writeRow(out, report.columns().stream().map(Column::label).toList());
        for (Map<String, Object> row : report.rows()) {
            Csv.writeRow(out, report.columns().stream().map(c -> cell(row.get(c.key()))).toList());
        }
        if (!report.totals().isEmpty()) {
            List<Object> totals = new ArrayList<>();
            for (int i = 0; i < report.columns().size(); i++) {
                Object v = report.totals().get(report.columns().get(i).key());
                totals.add(i == 0 ? "Total" : cell(v));
            }
            Csv.writeRow(out, totals);
        }
        return out.toString();
    }

    /** A number cell: not text, so the formula guard leaves a minus sign alone. */
    record NumberCell(String value) {
        @Override
        public String toString() {
            return value;
        }
    }

    private static Object cell(Object v) {
        if (v instanceof BigDecimal b) {
            return new NumberCell(b.toPlainString());
        }
        if (v instanceof Number) {
            return new NumberCell(v.toString());
        }
        if (v instanceof LocalDate d) {
            return new NumberCell(d.toString());
        }
        return v;
    }

    static String fileName(Report report) {
        return report.key() + "-" + report.range().from() + "-to-" + report.range().to() + ".csv";
    }
}
