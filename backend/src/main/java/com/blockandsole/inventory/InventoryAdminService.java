package com.blockandsole.inventory;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.catalog.CatalogueCache;
import com.blockandsole.catalog.ImageUrls;
import com.blockandsole.inventory.InventoryAdminApi.AdjustInput;
import com.blockandsole.inventory.InventoryAdminApi.AdjustMode;
import com.blockandsole.inventory.InventoryAdminApi.Alerts;
import com.blockandsole.inventory.InventoryAdminApi.Level;
import com.blockandsole.inventory.InventoryAdminApi.LocationTotals;
import com.blockandsole.inventory.InventoryAdminApi.MovementRow;
import com.blockandsole.inventory.InventoryAdminApi.Page;
import com.blockandsole.inventory.InventoryAdminApi.StockReport;
import com.blockandsole.inventory.InventoryAdminApi.StockRow;
import com.blockandsole.inventory.StockLedger.BelowReservedException;
import com.blockandsole.inventory.StockLedger.Movement;
import com.blockandsole.settings.SettingService;
import com.blockandsole.shared.csv.Csv;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stock for staff (spec section 10): every size at every location, low and out-of-stock alerts, totals per
 * location, adjustments with a reason, and the movement history.
 */
@Service
public class InventoryAdminService {

    /** Products whose sizes can run low or out: shown in the shop now or soon. */
    static final Set<String> SELLABLE = Set.of("ACTIVE", "COMING_SOON");
    static final Set<String> STATUSES = Set.of("LOW", "OUT");

    /** One size, joined to its product and the stock at active locations. Filters use {@code :threshold}. */
    private static final String VARIANTS = """
            SELECT pv.id, pv.sku, pv.size_label, pv.size_sort, pv.active AS variant_active, c.id AS colourway_id,
                   c.name AS colour_name, c.style_code, c.active AS colour_active, c.position AS colour_position,
                   p.id AS product_id, p.name AS product_name, p.status AS product_status, b.id AS brand_id,
                   b.name AS brand_name,
                   COALESCE(SUM(i.on_hand) FILTER (WHERE l.active), 0) AS on_hand,
                   COALESCE(SUM(i.reserved) FILTER (WHERE l.active), 0) AS reserved,
                   (p.status IN ('ACTIVE', 'COMING_SOON') AND pv.active AND c.active) AS sellable
            FROM product_variant pv
            JOIN colourway c ON c.id = pv.colourway_id
            JOIN product p ON p.id = c.product_id
            JOIN brand b ON b.id = p.brand_id
            LEFT JOIN inventory i ON i.variant_id = pv.id
            LEFT JOIN location l ON l.id = i.location_id
            WHERE p.status <> 'ARCHIVED'
            GROUP BY pv.id, c.id, p.id, b.id
            """;

    private static final String STATUS_SQL = """
            CASE WHEN NOT v.sellable THEN NULL
                 WHEN v.on_hand - v.reserved <= 0 THEN 'OUT'
                 WHEN v.on_hand - v.reserved <= :threshold THEN 'LOW'
                 ELSE 'OK' END
            """;

    private final JdbcClient jdbc;
    private final StockLedger ledger;
    private final AuditService audit;
    private final SettingService settings;
    private final ImageUrls imageUrls;
    private final CatalogueCache cache;

    InventoryAdminService(JdbcClient jdbc, StockLedger ledger, AuditService audit, SettingService settings,
                          ImageUrls imageUrls, CatalogueCache cache) {
        this.jdbc = jdbc;
        this.ledger = ledger;
        this.audit = audit;
        this.settings = settings;
        this.imageUrls = imageUrls;
        this.cache = cache;
    }

    /** Units available (all active locations) at or below which a sellable size counts as low. */
    public int threshold() {
        return settings.text("inventory.low-stock-threshold").map(v -> {
            try {
                return Math.max(0, Integer.parseInt(v));
            } catch (NumberFormatException e) {
                return 5;
            }
        }).orElse(5);
    }

    // --- list -----------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public Page<StockRow> list(String q, String status, Long brandId, Long variantId, int page, int pageSize) {
        int size = Math.min(100, Math.max(1, pageSize));
        int p = Math.max(1, page);
        List<String> where = new ArrayList<>();
        Map<String, Object> params = new HashMap<>();
        params.put("threshold", threshold());
        if (q != null && !q.isBlank()) {
            where.add("(lower(v.sku) LIKE :q OR lower(v.style_code) LIKE :q OR lower(v.product_name) LIKE :q)");
            params.put("q", "%" + q.trim().toLowerCase().replace("%", "\\%").replace("_", "\\_") + "%");
        }
        if (status != null && !status.isBlank()) {
            if (!STATUSES.contains(status)) {
                throw new ApiException(ErrorCode.MALFORMED_REQUEST, "Status is LOW or OUT.");
            }
            where.add("(" + STATUS_SQL + ") = :status");
            params.put("status", status);
        }
        if (brandId != null) {
            where.add("v.brand_id = :brand");
            params.put("brand", brandId);
        }
        if (variantId != null) {
            where.add("v.id = :variant");
            params.put("variant", variantId);
        }
        String filter = where.isEmpty() ? "TRUE" : String.join(" AND ", where);
        String sql = """
                WITH v AS (%s)
                SELECT v.*, %s AS stock_status, count(*) OVER () AS total,
                       th.storage_provider AS th_provider, th.storage_key AS th_key, th.url AS th_url, th.width AS th_width
                FROM v
                LEFT JOIN LATERAL (
                    SELECT i.storage_provider, i.storage_key, i.url, i.width FROM product_image i
                    WHERE i.colourway_id = v.colourway_id AND i.is_primary AND i.deleted_at IS NULL AND i.status = 'READY'
                    LIMIT 1) th ON TRUE
                WHERE %s
                ORDER BY v.product_name, v.product_id, v.colour_position, v.colourway_id, v.size_sort, v.id
                LIMIT :limit OFFSET :offset
                """.formatted(VARIANTS, STATUS_SQL, filter);
        long[] total = {0};
        List<Object[]> raw = jdbc.sql(sql).params(params).param("limit", size).param("offset", (long) (p - 1) * size)
                .query((rs, n) -> {
                    total[0] = rs.getLong("total");
                    String thumb = rs.getString("th_key") == null ? null
                            : imageUrls.thumbnail(rs.getString("th_provider"), rs.getString("th_key"), rs.getString("th_url"),
                                    (Integer) rs.getObject("th_width"));
                    int onHand = rs.getInt("on_hand");
                    int reserved = rs.getInt("reserved");
                    return new Object[] {rs.getLong("id"), rs.getString("sku"), rs.getLong("product_id"),
                            rs.getString("product_name"), rs.getString("product_status"), rs.getString("brand_name"),
                            rs.getString("colour_name"), rs.getString("style_code"), rs.getString("size_label"),
                            rs.getBoolean("variant_active") && rs.getBoolean("colour_active"), thumb, onHand, reserved,
                            rs.getString("stock_status")};
                }).list();
        Map<Long, List<Level>> levels = levels(raw.stream().map(r -> (Long) r[0]).toList());
        List<StockRow> rows = raw.stream().map(r -> {
            int onHand = (int) r[11];
            int reserved = (int) r[12];
            return new StockRow((Long) r[0], (String) r[1], (Long) r[2], (String) r[3], (String) r[4], (String) r[5],
                    (String) r[6], (String) r[7], (String) r[8], (Boolean) r[9], (String) r[10],
                    levels.getOrDefault((Long) r[0], List.of()), onHand, reserved, Math.max(0, onHand - reserved),
                    (String) r[13]);
        }).toList();
        return new Page<>(rows, p, size, total[0]);
    }

    /** Stock rows of these sizes at every location that holds a row, active locations first. */
    private Map<Long, List<Level>> levels(List<Long> variantIds) {
        Map<Long, List<Level>> out = new HashMap<>();
        if (variantIds.isEmpty()) {
            return out;
        }
        jdbc.sql("""
                        SELECT i.variant_id, i.location_id, i.on_hand, i.reserved FROM inventory i
                        JOIN location l ON l.id = i.location_id
                        WHERE i.variant_id IN (:ids) AND l.active ORDER BY l.ships_online DESC, l.id
                        """)
                .param("ids", variantIds)
                .query((rs, n) -> out.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                        .add(new Level(rs.getLong(2), rs.getInt(3), rs.getInt(4), Math.max(0, rs.getInt(3) - rs.getInt(4)))))
                .list();
        return out;
    }

    @Transactional(readOnly = true)
    public Alerts alerts() {
        int threshold = threshold();
        return jdbc.sql("""
                        WITH v AS (%s), s AS (SELECT %s AS stock_status FROM v)
                        SELECT count(*) FILTER (WHERE stock_status = 'LOW'), count(*) FILTER (WHERE stock_status = 'OUT') FROM s
                        """.formatted(VARIANTS, STATUS_SQL.replace(":threshold", String.valueOf(threshold))))
                .query((rs, n) -> new Alerts(threshold, rs.getInt(1), rs.getInt(2))).single();
    }

    /** The sizes one store keeps that are low or sold out there. Store staff see these instead of the whole chain's. */
    @Transactional(readOnly = true)
    public Alerts alerts(long locationId) {
        int threshold = threshold();
        return jdbc.sql("""
                        SELECT count(*) FILTER (WHERE free BETWEEN 1 AND :t), count(*) FILTER (WHERE free <= 0) FROM (
                            SELECT i.on_hand - i.reserved AS free FROM inventory i JOIN product_variant pv ON pv.id = i.variant_id
                            JOIN colourway c ON c.id = pv.colourway_id JOIN product p ON p.id = c.product_id
                            WHERE i.location_id = :l AND p.status IN ('ACTIVE', 'COMING_SOON') AND pv.active AND c.active) s
                        """)
                .param("t", threshold).param("l", locationId)
                .query((rs, n) -> new Alerts(threshold, rs.getInt(1), rs.getInt(2))).single();
    }

    /** The report with one store's figures only: its totals, its alerts and what is on its way to it. */
    @Transactional(readOnly = true)
    public StockReport reportFor(StockReport all, long locationId) {
        List<LocationTotals> mine = all.locations().stream().filter(l -> l.locationId() == locationId).toList();
        int inTransit = jdbc.sql("""
                        SELECT COALESCE(SUM(tl.quantity), 0) FROM stock_transfer_line tl JOIN stock_transfer t ON t.id = tl.transfer_id
                        WHERE t.status = 'IN_TRANSIT' AND t.to_location_id = :l
                        """).param("l", locationId).query(Integer.class).single();
        int onOrder = jdbc.sql("""
                        SELECT COALESCE(SUM(pl.quantity_ordered - pl.quantity_received), 0) FROM purchase_order_line pl
                        JOIN purchase_order po ON po.id = pl.purchase_order_id
                        WHERE po.status IN ('SENT', 'PARTLY_RECEIVED') AND po.location_id = :l
                        """).param("l", locationId).query(Integer.class).single();
        BigDecimal value = !all.costVisible() ? null
                : mine.stream().map(LocationTotals::stockValue).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new StockReport(mine, alerts(locationId), inTransit, onOrder, value, all.costVisible());
    }

    // --- report ---------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public StockReport report(boolean costView) {
        List<LocationTotals> locations = jdbc.sql("""
                        SELECT l.id, l.code, l.name, l.type, l.ships_online,
                               count(*) FILTER (WHERE i.on_hand > 0) AS skus,
                               COALESCE(SUM(i.on_hand), 0) AS on_hand, COALESCE(SUM(i.reserved), 0) AS reserved,
                               SUM(i.on_hand * c.cost_price) AS stock_value
                        FROM location l
                        LEFT JOIN inventory i ON i.location_id = l.id
                        LEFT JOIN product_variant pv ON pv.id = i.variant_id
                        LEFT JOIN colourway c ON c.id = pv.colourway_id
                        WHERE l.active
                        GROUP BY l.id ORDER BY l.ships_online DESC, l.type, l.name
                        """)
                .query((rs, n) -> new LocationTotals(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
                        rs.getString("type"), rs.getBoolean("ships_online"), rs.getInt("skus"), rs.getInt("on_hand"),
                        rs.getInt("reserved"), Math.max(0, rs.getInt("on_hand") - rs.getInt("reserved")),
                        costView ? money(rs.getBigDecimal("stock_value")) : null))
                .list();
        int inTransit = jdbc.sql("""
                        SELECT COALESCE(SUM(tl.quantity), 0) FROM stock_transfer_line tl
                        JOIN stock_transfer t ON t.id = tl.transfer_id WHERE t.status = 'IN_TRANSIT'
                        """).query(Integer.class).single();
        int onOrder = jdbc.sql("""
                        SELECT COALESCE(SUM(pl.quantity_ordered - pl.quantity_received), 0) FROM purchase_order_line pl
                        JOIN purchase_order po ON po.id = pl.purchase_order_id WHERE po.status IN ('SENT', 'PARTLY_RECEIVED')
                        """).query(Integer.class).single();
        BigDecimal value = null;
        if (costView) {
            value = locations.stream().map(LocationTotals::stockValue).reduce(BigDecimal.ZERO, BigDecimal::add);
        }
        return new StockReport(locations, alerts(), inTransit, onOrder, value, costView);
    }

    private static BigDecimal money(BigDecimal value) {
        return value == null ? BigDecimal.ZERO.setScale(2) : value.setScale(2, java.math.RoundingMode.HALF_UP);
    }

    // --- adjustments ----------------------------------------------------------------------------

    @Transactional
    public StockRow adjust(AdjustInput in, long actorId) {
        var variant = jdbc.sql("""
                        SELECT pv.sku, p.name FROM product_variant pv JOIN colourway c ON c.id = pv.colourway_id
                        JOIN product p ON p.id = c.product_id WHERE pv.id = :id
                        """)
                .param("id", in.variantId()).query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)})
                .optional().orElseThrow(() -> ApiException.notFound("Size"));
        String location = jdbc.sql("SELECT name FROM location WHERE id = :id AND active").param("id", in.locationId())
                .query(String.class).optional()
                .orElseThrow(() -> invalid("locationId", "Choose an active location."));
        if (in.mode() != AdjustMode.SET && in.quantity() == 0) {
            throw invalid("quantity", "Enter at least 1 unit.");
        }
        int current = ledger.lock(in.variantId(), in.locationId()).map(c -> c[0]).orElse(0);
        int change = switch (in.mode()) {
            case ADD -> in.quantity();
            case REMOVE -> -in.quantity();
            case SET -> in.quantity() - current;
        };
        if (change == 0) {
            throw invalid("quantity", "This leaves the stock as it is (" + current + " on hand).");
        }
        String note = in.note() == null || in.note().isBlank() ? null : in.note().trim();
        StockLedger.Result result;
        try {
            result = ledger.change(in.variantId(), in.locationId(), change,
                    new Movement("ADJUSTMENT", "admin-adjustment", actorId, in.reason(), note));
        } catch (BelowReservedException e) {
            throw invalid("quantity", e.reserved() > 0
                    ? "Only " + e.available() + " unit(s) can be removed: " + e.reserved() + " are reserved for customers' checkouts."
                    : "Only " + e.onHand() + " unit(s) are on hand.");
        }
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("location", location);
        before.put("onHand", result.onHandBefore());
        Map<String, Object> after = new LinkedHashMap<>(before);
        after.put("onHand", result.onHandAfter());
        after.put("reason", in.reason());
        if (note != null) {
            after.put("note", note);
        }
        audit.record(actorId, new Change("stock.adjust", "variant", in.variantId(),
                (change > 0 ? "Added " + change : "Removed " + -change) + " of " + variant[0] + " (" + variant[1] + ") at " + location,
                before, after));
        cache.evictAll();
        return list(null, null, null, in.variantId(), 1, 1).items().getFirst();
    }

    // --- history --------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public Page<MovementRow> movements(Long variantId, Long locationId, String reason, LocalDate from, LocalDate to,
                                       int page, int pageSize) {
        int size = Math.min(100, Math.max(1, pageSize));
        int p = Math.max(1, page);
        ZoneId zone = settings.text("store.time-zone").map(ZoneId::of).orElse(ZoneId.of("America/Toronto"));
        List<String> where = new ArrayList<>();
        Map<String, Object> params = new HashMap<>();
        if (variantId != null) {
            where.add("m.variant_id = :variant");
            params.put("variant", variantId);
        }
        if (locationId != null) {
            where.add("m.location_id = :location");
            params.put("location", locationId);
        }
        if (reason != null && !reason.isBlank()) {
            where.add("m.reason = :reason");
            params.put("reason", reason);
        }
        if (from != null) {
            where.add("m.created_at >= :from");
            params.put("from", Timestamp.from(from.atStartOfDay(zone).toInstant()));
        }
        if (to != null) {
            where.add("m.created_at < :to");
            params.put("to", Timestamp.from(to.plusDays(1).atStartOfDay(zone).toInstant()));
        }
        String filter = where.isEmpty() ? "TRUE" : String.join(" AND ", where);
        long total = jdbc.sql("SELECT count(*) FROM stock_movement m WHERE " + filter).params(params)
                .query(Long.class).single();
        List<MovementRow> rows = jdbc.sql("""
                        SELECT m.*, pv.sku, pv.size_label, c.name AS colour_name, p.name AS product_name,
                               l.name AS location_name, trim(u.first_name || ' ' || u.last_name) AS user_name
                        FROM stock_movement m
                        JOIN product_variant pv ON pv.id = m.variant_id
                        JOIN colourway c ON c.id = pv.colourway_id
                        JOIN product p ON p.id = c.product_id
                        JOIN location l ON l.id = m.location_id
                        LEFT JOIN app_user u ON u.id = m.user_id AND EXISTS (
                            SELECT 1 FROM user_role ur JOIN role r ON r.code = ur.role_code
                            WHERE ur.user_id = u.id AND r.is_staff)
                        WHERE %s
                        ORDER BY m.created_at DESC, m.id DESC
                        LIMIT :limit OFFSET :offset
                        """.formatted(filter))
                .params(params).param("limit", size).param("offset", (long) (p - 1) * size)
                .query((rs, n) -> new MovementRow(rs.getLong("id"), rs.getTimestamp("created_at").toInstant(),
                        rs.getLong("variant_id"), rs.getString("sku"), rs.getString("product_name"),
                        rs.getString("colour_name"), rs.getString("size_label"), rs.getLong("location_id"),
                        rs.getString("location_name"), rs.getInt("on_hand_change"), rs.getInt("reserved_change"),
                        rs.getString("reason"), rs.getString("adjustment_reason"), rs.getString("note"),
                        // Checkout references are order numbers; customers' names never appear here.
                        rs.getString("reference"), rs.getString("user_name")))
                .list();
        return new Page<>(rows, p, size, total);
    }

    // --- export ---------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public String export() {
        List<Object[]> locations = jdbc.sql("SELECT id, code FROM location WHERE active ORDER BY ships_online DESC, id")
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)}).list();
        List<String> header = new ArrayList<>(List.of("sku", "product", "colour", "size", "product_status"));
        for (Object[] l : locations) {
            header.add(l[1] + "_on_hand");
            header.add(l[1] + "_reserved");
        }
        header.addAll(List.of("available", "stock_status"));
        StringBuilder out = new StringBuilder("﻿");
        Csv.writeRow(out, header);
        int threshold = threshold();
        Map<Long, Map<Long, int[]>> stock = new HashMap<>();
        jdbc.sql("SELECT variant_id, location_id, on_hand, reserved FROM inventory")
                .query((rs, n) -> stock.computeIfAbsent(rs.getLong(1), k -> new HashMap<>())
                        .put(rs.getLong(2), new int[] {rs.getInt(3), rs.getInt(4)}))
                .list();
        jdbc.sql("WITH v AS (" + VARIANTS + ") SELECT v.*, " + STATUS_SQL + " AS stock_status FROM v "
                        + "ORDER BY v.product_name, v.product_id, v.colour_position, v.colourway_id, v.size_sort, v.id")
                .param("threshold", threshold)
                .query((rs, n) -> {
                    List<Object> cells = new ArrayList<>(List.of(rs.getString("sku"), rs.getString("product_name"),
                            rs.getString("colour_name"), rs.getString("size_label"), rs.getString("product_status")));
                    Map<Long, int[]> at = stock.getOrDefault(rs.getLong("id"), Map.of());
                    for (Object[] l : locations) {
                        int[] level = at.getOrDefault((Long) l[0], new int[] {0, 0});
                        cells.add(level[0]);
                        cells.add(level[1]);
                    }
                    cells.add(Math.max(0, rs.getInt("on_hand") - rs.getInt("reserved")));
                    String status = rs.getString("stock_status");
                    cells.add(status == null ? "" : status);
                    Csv.writeRow(out, cells);
                    return null;
                }).list();
        return out.toString();
    }

    static ApiException invalid(String field, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.",
                List.of(new FieldErrorDto(field, "Invalid", message)));
    }
}
