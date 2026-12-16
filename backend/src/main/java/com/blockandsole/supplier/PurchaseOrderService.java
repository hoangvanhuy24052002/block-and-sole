package com.blockandsole.supplier;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.catalog.CatalogueCache;
import com.blockandsole.inventory.InventoryAdminApi.Page;
import com.blockandsole.inventory.InventoryAdminApi.PoLineInput;
import com.blockandsole.inventory.InventoryAdminApi.PurchaseOrderInput;
import com.blockandsole.inventory.InventoryAdminApi.PurchaseOrderLine;
import com.blockandsole.inventory.InventoryAdminApi.PurchaseOrderRow;
import com.blockandsole.inventory.InventoryAdminApi.PurchaseOrderView;
import com.blockandsole.inventory.InventoryAdminApi.ReceiveInput;
import com.blockandsole.inventory.InventoryAdminApi.ReceiveLine;
import com.blockandsole.inventory.StockLedger;
import com.blockandsole.inventory.StockLedger.Movement;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Purchase orders (spec section 10): draft → sent → partly received → received, or cancelled. Only drafts can be
 * edited. Receiving adds the units at the delivery location with a RECEIVED stock movement. Unit costs are read
 * and written only for staff with {@code cost.view}; others keep the saved costs untouched.
 */
@Service
public class PurchaseOrderService {

    static final Set<String> OPEN = Set.of("SENT", "PARTLY_RECEIVED");

    private final JdbcClient jdbc;
    private final StockLedger ledger;
    private final AuditService audit;
    private final CatalogueCache cache;
    private final Clock clock;

    PurchaseOrderService(JdbcClient jdbc, StockLedger ledger, AuditService audit, CatalogueCache cache, Clock clock) {
        this.jdbc = jdbc;
        this.ledger = ledger;
        this.audit = audit;
        this.cache = cache;
        this.clock = clock;
    }

    private record Head(long id, String number, long supplierId, long locationId, String status, long version) {
    }

    @Transactional(readOnly = true)
    public Page<PurchaseOrderRow> list(String status, Long supplierId, int page, int pageSize, boolean costView) {
        int size = Math.min(100, Math.max(1, pageSize));
        int p = Math.max(1, page);
        List<String> where = new ArrayList<>();
        Map<String, Object> params = new HashMap<>();
        if (status != null && !status.isBlank()) {
            where.add("po.status = :status");
            params.put("status", status);
        }
        if (supplierId != null) {
            where.add("po.supplier_id = :supplier");
            params.put("supplier", supplierId);
        }
        String filter = where.isEmpty() ? "TRUE" : String.join(" AND ", where);
        long total = jdbc.sql("SELECT count(*) FROM purchase_order po WHERE " + filter).params(params).query(Long.class).single();
        List<PurchaseOrderRow> rows = jdbc.sql("""
                        SELECT po.*, s.name AS supplier_name, l.name AS location_name,
                               count(pl.id) AS lines, COALESCE(SUM(pl.quantity_ordered), 0) AS ordered,
                               COALESCE(SUM(pl.quantity_received), 0) AS received,
                               SUM(pl.quantity_ordered * pl.unit_cost) AS total_cost
                        FROM purchase_order po
                        JOIN supplier s ON s.id = po.supplier_id
                        JOIN location l ON l.id = po.location_id
                        LEFT JOIN purchase_order_line pl ON pl.purchase_order_id = po.id
                        WHERE %s GROUP BY po.id, s.name, l.name
                        ORDER BY po.created_at DESC, po.id DESC LIMIT :limit OFFSET :offset
                        """.formatted(filter))
                .params(params).param("limit", size).param("offset", (long) (p - 1) * size)
                .query((rs, n) -> new PurchaseOrderRow(rs.getLong("id"), rs.getString("po_number"), rs.getLong("supplier_id"),
                        rs.getString("supplier_name"), rs.getLong("location_id"), rs.getString("location_name"),
                        rs.getString("status"), date(rs.getDate("expected_on")), rs.getInt("lines"), rs.getInt("ordered"),
                        rs.getInt("received"), costView ? money(rs.getBigDecimal("total_cost")) : null,
                        rs.getTimestamp("created_at").toInstant(), instant(rs.getTimestamp("sent_at"))))
                .list();
        return new Page<>(rows, p, size, total);
    }

    @Transactional(readOnly = true)
    public PurchaseOrderView get(long id, boolean costView) {
        var head = jdbc.sql("""
                        SELECT po.*, s.name AS supplier_name, s.email AS supplier_email, l.name AS location_name,
                               trim(u.first_name || ' ' || u.last_name) AS created_name
                        FROM purchase_order po
                        JOIN supplier s ON s.id = po.supplier_id
                        JOIN location l ON l.id = po.location_id
                        LEFT JOIN app_user u ON u.id = po.created_by
                        WHERE po.id = :id
                        """)
                .param("id", id)
                .query((rs, n) -> new Object[] {rs.getString("po_number"), rs.getLong("supplier_id"),
                        rs.getString("supplier_name"), rs.getString("supplier_email"), rs.getLong("location_id"),
                        rs.getString("location_name"), rs.getString("status"), date(rs.getDate("expected_on")),
                        rs.getString("note"), rs.getString("created_name"), rs.getTimestamp("created_at").toInstant(),
                        instant(rs.getTimestamp("sent_at")), instant(rs.getTimestamp("received_at")),
                        instant(rs.getTimestamp("cancelled_at")), rs.getLong("version")})
                .optional().orElseThrow(() -> ApiException.notFound("Purchase order"));
        List<PurchaseOrderLine> lines = jdbc.sql("""
                        SELECT pl.*, pv.sku, pv.size_label, c.name AS colour_name, p.name AS product_name
                        FROM purchase_order_line pl
                        JOIN product_variant pv ON pv.id = pl.variant_id
                        JOIN colourway c ON c.id = pv.colourway_id
                        JOIN product p ON p.id = c.product_id
                        WHERE pl.purchase_order_id = :id ORDER BY p.name, c.position, pv.size_sort, pl.id
                        """)
                .param("id", id)
                .query((rs, n) -> new PurchaseOrderLine(rs.getLong("id"), rs.getLong("variant_id"), rs.getString("sku"),
                        rs.getString("product_name"), rs.getString("colour_name"), rs.getString("size_label"),
                        rs.getInt("quantity_ordered"), rs.getInt("quantity_received"),
                        costView ? rs.getBigDecimal("unit_cost") : null))
                .list();
        BigDecimal total = null;
        if (costView) {
            total = lines.stream().filter(l -> l.unitCost() != null)
                    .map(l -> l.unitCost().multiply(BigDecimal.valueOf(l.quantityOrdered())))
                    .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, java.math.RoundingMode.HALF_UP);
        }
        return new PurchaseOrderView(id, (String) head[0], (Long) head[1], (String) head[2], (String) head[3],
                (Long) head[4], (String) head[5], (String) head[6], (java.time.LocalDate) head[7], (String) head[8], lines,
                total, costView, (String) head[9], (Instant) head[10], (Instant) head[11], (Instant) head[12],
                (Instant) head[13], (Long) head[14]);
    }

    @Transactional
    public long create(PurchaseOrderInput in, boolean costView, long actorId) {
        checkHead(in);
        checkLines(in.lines());
        String number = "PO-" + jdbc.sql("SELECT nextval('purchase_order_number_seq')").query(Long.class).single();
        Timestamp now = Timestamp.from(clock.instant());
        long id = jdbc.sql("""
                        INSERT INTO purchase_order (po_number, supplier_id, location_id, expected_on, note, created_by,
                                                    created_at, updated_at)
                        VALUES (:number, :supplier, :location, :expected, :note, :user, :now, :now) RETURNING id
                        """)
                .param("number", number).param("supplier", in.supplierId()).param("location", in.locationId())
                .param("expected", in.expectedOn() == null ? null : Date.valueOf(in.expectedOn()), java.sql.Types.DATE)
                .param("note", blank(in.note())).param("user", actorId).param("now", now)
                .query(Long.class).single();
        Map<Long, BigDecimal> noSavedCosts = Map.of();
        insertLines(id, in.lines(), costView, noSavedCosts);
        audit.record(actorId, new Change("purchase-order.create", "purchase-order", id, "Created purchase order " + number,
                null, snapshot(id)));
        return id;
    }

    @Transactional
    public long update(long id, PurchaseOrderInput in, boolean costView, long actorId) {
        Head head = lock(id, in.version());
        if (!"DRAFT".equals(head.status())) {
            throw new ApiException(ErrorCode.CONFLICT, "Only a draft purchase order can be edited.");
        }
        checkHead(in);
        checkLines(in.lines());
        Map<String, Object> before = snapshot(id);
        // Staff without cost access never see costs, so a line they keep keeps its saved cost.
        Map<Long, BigDecimal> savedCosts = new HashMap<>();
        jdbc.sql("SELECT variant_id, unit_cost FROM purchase_order_line WHERE purchase_order_id = :id AND unit_cost IS NOT NULL")
                .param("id", id).query((rs, n) -> savedCosts.put(rs.getLong(1), rs.getBigDecimal(2))).list();
        jdbc.sql("""
                        UPDATE purchase_order SET supplier_id = :supplier, location_id = :location, expected_on = :expected,
                            note = :note, version = version + 1, updated_at = :now WHERE id = :id
                        """)
                .param("supplier", in.supplierId()).param("location", in.locationId())
                .param("expected", in.expectedOn() == null ? null : Date.valueOf(in.expectedOn()), java.sql.Types.DATE)
                .param("note", blank(in.note())).param("now", Timestamp.from(clock.instant())).param("id", id).update();
        jdbc.sql("DELETE FROM purchase_order_line WHERE purchase_order_id = :id").param("id", id).update();
        insertLines(id, in.lines(), costView, savedCosts);
        audit.record(actorId, new Change("purchase-order.update", "purchase-order", id, "Changed purchase order " + head.number(),
                before, snapshot(id)));
        return id;
    }

    /** Marks the order as sent to the supplier (staff send the PDF themselves). */
    @Transactional
    public long send(long id, long version, long actorId) {
        Head head = lock(id, version);
        if (!"DRAFT".equals(head.status())) {
            throw new ApiException(ErrorCode.CONFLICT, "This purchase order was already sent.");
        }
        boolean supplierActive = jdbc.sql("SELECT active FROM supplier WHERE id = :id").param("id", head.supplierId())
                .query(Boolean.class).single();
        if (!supplierActive) {
            throw new ApiException(ErrorCode.CONFLICT, "The supplier is switched off. Switch it on or choose another supplier.");
        }
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.sql("UPDATE purchase_order SET status = 'SENT', sent_at = :now, version = version + 1, updated_at = :now WHERE id = :id")
                .param("now", now).param("id", id).update();
        audit.record(actorId, new Change("purchase-order.send", "purchase-order", id, "Sent purchase order " + head.number(),
                Map.of("status", "DRAFT"), Map.of("status", "SENT")));
        return id;
    }

    /** Receives some or all of what is still due; each line can arrive over several deliveries. */
    @Transactional
    public long receive(long id, ReceiveInput in, long actorId) {
        Head head = lock(id, in.version());
        if (!OPEN.contains(head.status())) {
            throw new ApiException(ErrorCode.CONFLICT, "Only a sent purchase order can be received.");
        }
        boolean locationActive = jdbc.sql("SELECT active FROM location WHERE id = :id").param("id", head.locationId())
                .query(Boolean.class).single();
        if (!locationActive) {
            throw new ApiException(ErrorCode.CONFLICT, "The delivery location is switched off.");
        }
        Map<Long, int[]> due = new HashMap<>();
        Map<Long, Long> variants = new HashMap<>();
        Map<Long, String> skus = new HashMap<>();
        jdbc.sql("""
                        SELECT pl.id, pl.variant_id, pl.quantity_ordered, pl.quantity_received, pv.sku
                        FROM purchase_order_line pl JOIN product_variant pv ON pv.id = pl.variant_id
                        WHERE pl.purchase_order_id = :id
                        """)
                .param("id", id)
                .query((rs, n) -> {
                    due.put(rs.getLong(1), new int[] {rs.getInt(3), rs.getInt(4)});
                    variants.put(rs.getLong(1), rs.getLong(2));
                    skus.put(rs.getLong(1), rs.getString(5));
                    return null;
                }).list();
        List<FieldErrorDto> errors = new ArrayList<>();
        Map<Long, Integer> now = new LinkedHashMap<>();
        for (ReceiveLine r : in.lines()) {
            int[] line = due.get(r.lineId());
            if (line == null) {
                errors.add(new FieldErrorDto("lines." + r.lineId(), "NotFound", "This line is not part of the order."));
            } else if (r.quantity() > line[0] - line[1]) {
                errors.add(new FieldErrorDto("lines." + r.lineId(), "TooMany",
                        skus.get(r.lineId()) + ": only " + (line[0] - line[1]) + " still due."));
            } else if (r.quantity() > 0) {
                now.merge(r.lineId(), r.quantity(), Integer::sum);
            }
        }
        if (errors.isEmpty() && now.isEmpty()) {
            errors.add(new FieldErrorDto("lines", "Empty", "Enter at least one received quantity."));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some quantities are not valid.", errors);
        }
        List<Long> ordered = new ArrayList<>(now.keySet());
        ordered.sort((a, b) -> Long.compare(variants.get(a), variants.get(b)));
        Map<String, Integer> receivedSkus = new LinkedHashMap<>();
        for (Long lineId : ordered) {
            int quantity = now.get(lineId);
            ledger.change(variants.get(lineId), head.locationId(), quantity, Movement.of("RECEIVED", head.number(), actorId));
            jdbc.sql("UPDATE purchase_order_line SET quantity_received = quantity_received + :q WHERE id = :id")
                    .param("q", quantity).param("id", lineId).update();
            receivedSkus.put(skus.get(lineId), quantity);
        }
        boolean complete = jdbc.sql("""
                        SELECT bool_and(quantity_received = quantity_ordered) FROM purchase_order_line WHERE purchase_order_id = :id
                        """).param("id", id).query(Boolean.class).single();
        String status = complete ? "RECEIVED" : "PARTLY_RECEIVED";
        Timestamp at = Timestamp.from(clock.instant());
        jdbc.sql("""
                        UPDATE purchase_order SET status = :status, received_at = CASE WHEN :complete THEN :at ELSE received_at END,
                            version = version + 1, updated_at = :at WHERE id = :id
                        """)
                .param("status", status).param("complete", complete).param("at", at).param("id", id).update();
        int units = receivedSkus.values().stream().mapToInt(Integer::intValue).sum();
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("status", status);
        after.put("received", receivedSkus);
        audit.record(actorId, new Change("purchase-order.receive", "purchase-order", id,
                "Received " + units + " unit(s) on purchase order " + head.number(), Map.of("status", head.status()), after));
        cache.evictAll();
        return id;
    }

    /** Nothing more is coming. Units already received stay. */
    @Transactional
    public long cancel(long id, long version, long actorId) {
        Head head = lock(id, version);
        if (!"DRAFT".equals(head.status()) && !OPEN.contains(head.status())) {
            throw new ApiException(ErrorCode.CONFLICT, "A received or cancelled purchase order cannot be cancelled.");
        }
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.sql("UPDATE purchase_order SET status = 'CANCELLED', cancelled_at = :now, version = version + 1, updated_at = :now WHERE id = :id")
                .param("now", now).param("id", id).update();
        audit.record(actorId, new Change("purchase-order.cancel", "purchase-order", id, "Cancelled purchase order " + head.number(),
                Map.of("status", head.status()), Map.of("status", "CANCELLED")));
        return id;
    }

    // ---------------------------------------------------------------------------------------------

    private Head lock(long id, Long version) {
        Head head = jdbc.sql("SELECT * FROM purchase_order WHERE id = :id FOR UPDATE").param("id", id)
                .query((rs, n) -> new Head(id, rs.getString("po_number"), rs.getLong("supplier_id"), rs.getLong("location_id"),
                        rs.getString("status"), rs.getLong("version")))
                .optional().orElseThrow(() -> ApiException.notFound("Purchase order"));
        if (version == null || version != head.version()) {
            throw new ApiException(ErrorCode.STALE_VERSION, "Someone else changed this purchase order since you opened it. Reload and try again.");
        }
        return head;
    }

    private void checkHead(PurchaseOrderInput in) {
        List<FieldErrorDto> errors = new ArrayList<>();
        boolean supplier = jdbc.sql("SELECT EXISTS (SELECT 1 FROM supplier WHERE id = :id AND active)")
                .param("id", in.supplierId()).query(Boolean.class).single();
        if (!supplier) {
            errors.add(new FieldErrorDto("supplierId", "Invalid", "Choose an active supplier."));
        }
        boolean location = jdbc.sql("SELECT EXISTS (SELECT 1 FROM location WHERE id = :id AND active)")
                .param("id", in.locationId()).query(Boolean.class).single();
        if (!location) {
            errors.add(new FieldErrorDto("locationId", "Invalid", "Choose an active location."));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.", errors);
        }
    }

    private void checkLines(List<PoLineInput> lines) {
        Set<Long> seen = new HashSet<>();
        List<FieldErrorDto> errors = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            if (!seen.add(lines.get(i).variantId())) {
                errors.add(new FieldErrorDto("lines[" + i + "]", "Duplicate", "This size is already on the order."));
            }
        }
        int found = jdbc.sql("SELECT count(*) FROM product_variant WHERE id IN (:ids)").param("ids", seen)
                .query(Integer.class).single();
        if (found != seen.size()) {
            errors.add(new FieldErrorDto("lines", "NotFound", "Some sizes no longer exist. Reload and try again."));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some lines are not valid.", errors);
        }
    }

    private void insertLines(long id, List<PoLineInput> lines, boolean costView, Map<Long, BigDecimal> savedCosts) {
        for (PoLineInput line : lines) {
            BigDecimal cost = costView ? line.unitCost() : savedCosts.get(line.variantId());
            jdbc.sql("""
                            INSERT INTO purchase_order_line (purchase_order_id, variant_id, quantity_ordered, unit_cost)
                            VALUES (:po, :v, :q, :cost)
                            """)
                    .param("po", id).param("v", line.variantId()).param("q", line.quantity())
                    .param("cost", cost, java.sql.Types.NUMERIC).update();
        }
    }

    /** What the audit log keeps: head fields and quantities per SKU. Costs are left out (cost access only). */
    private Map<String, Object> snapshot(long id) {
        Map<String, Object> m = new LinkedHashMap<>();
        jdbc.sql("SELECT supplier_id, location_id, expected_on, note FROM purchase_order WHERE id = :id").param("id", id)
                .query((rs, n) -> {
                    m.put("supplierId", rs.getLong(1));
                    m.put("locationId", rs.getLong(2));
                    m.put("expectedOn", rs.getDate(3) == null ? null : rs.getDate(3).toString());
                    m.put("note", rs.getString(4));
                    return null;
                }).list();
        Map<String, Integer> lines = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT pv.sku, pl.quantity_ordered FROM purchase_order_line pl
                        JOIN product_variant pv ON pv.id = pl.variant_id WHERE pl.purchase_order_id = :id ORDER BY pl.id
                        """)
                .param("id", id).query((rs, n) -> lines.put(rs.getString(1), rs.getInt(2))).list();
        m.put("lines", lines);
        return m;
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static BigDecimal money(BigDecimal value) {
        return value == null ? null : value.setScale(2, java.math.RoundingMode.HALF_UP);
    }

    private static java.time.LocalDate date(Date date) {
        return date == null ? null : date.toLocalDate();
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
