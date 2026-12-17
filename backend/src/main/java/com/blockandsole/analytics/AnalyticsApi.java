package com.blockandsole.analytics;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Dashboard and report bodies (Phase 10b, D72). Every figure comes from the database; a value that cannot be
 * worked out (an average over no orders, a change from zero) is null, and the page shows "Not available".
 */
public final class AnalyticsApi {

    private AnalyticsApi() {
    }

    /** The dates asked for and the same number of days just before, all in the store time zone. */
    public record Range(LocalDate from, LocalDate to, LocalDate previousFrom, LocalDate previousTo, String timeZone) {
    }

    /**
     * One KPI card. {@code kind}: MONEY or COUNT. {@code previous} is the value for the previous period, or null
     * for figures that describe the store right now (work to do, stock), which have no history to compare with.
     */
    public record Kpi(String key, String kind, BigDecimal value, BigDecimal previous) {
    }

    /** {@code bucket}: DAY, WEEK (starting Monday) or MONTH; every bucket in the range is present. */
    public record Chart(String bucket, List<Point> points) {
    }

    public record Point(LocalDate start, BigDecimal netSales, long orders) {
    }

    public record TopProduct(long productId, String name, String brand, String image, long units, BigDecimal sales) {
    }

    public record LowStock(long productId, String name, String brand, String size, String sku, int available,
                           String image) {
    }

    public record Dashboard(Range range, List<Kpi> sales, List<Kpi> work, Chart chart, List<TopProduct> topProducts,
                            List<LowStock> lowStock, int lowStockThreshold) {
    }

    /** {@code kind}: TEXT, DATE, COUNT, MONEY, PERCENT or DECIMAL. */
    public record Column(String key, String label, String kind) {
    }

    /**
     * A report as a table: the same rows feed the page and the CSV file. {@code totals} uses the column keys
     * (a missing key means no total for that column); {@code notes} explain the definitions shown.
     */
    public record Report(String key, String title, Range range, String groupBy, List<Column> columns,
                         List<Map<String, Object>> rows, Map<String, Object> totals, List<String> notes) {
    }

    /** The reports on offer, for the menu. */
    public record ReportInfo(String key, String title, boolean grouped) {
    }
}
