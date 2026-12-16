package com.blockandsole.inventory;

import static com.blockandsole.inventory.InventoryAdminService.invalid;
import static com.blockandsole.inventory.LocationAdminService.blankToNull;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.catalog.CatalogueCache;
import com.blockandsole.inventory.InventoryAdminApi.LineInput;
import com.blockandsole.inventory.InventoryAdminApi.Page;
import com.blockandsole.inventory.InventoryAdminApi.ReceiveInput;
import com.blockandsole.inventory.InventoryAdminApi.ReceiveLine;
import com.blockandsole.inventory.InventoryAdminApi.TransferInput;
import com.blockandsole.inventory.InventoryAdminApi.TransferLine;
import com.blockandsole.inventory.InventoryAdminApi.TransferRow;
import com.blockandsole.inventory.InventoryAdminApi.TransferView;
import com.blockandsole.inventory.StockLedger.BelowReservedException;
import com.blockandsole.inventory.StockLedger.Movement;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.sql.Timestamp;
import java.time.Clock;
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
 * Moving stock between locations (spec section 10): a draft lists sizes and quantities; sending takes the units
 * out of the source (they are in transit and count nowhere); receiving adds what arrived at the destination.
 * Fewer received than sent is recorded on the line. Cancelling a transfer in transit puts the units back.
 */
@Service
public class TransferService {

    private final JdbcClient jdbc;
    private final StockLedger ledger;
    private final AuditService audit;
    private final CatalogueCache cache;
    private final Clock clock;

    TransferService(JdbcClient jdbc, StockLedger ledger, AuditService audit, CatalogueCache cache, Clock clock) {
        this.jdbc = jdbc;
        this.ledger = ledger;
        this.audit = audit;
        this.cache = cache;
        this.clock = clock;
    }

    private record Head(long id, String number, long from, long to, String status, long version) {
    }

    @Transactional(readOnly = true)
    public Page<TransferRow> list(String status, Long locationId, int page, int pageSize) {
        int size = Math.min(100, Math.max(1, pageSize));
        int p = Math.max(1, page);
        List<String> where = new ArrayList<>();
        Map<String, Object> params = new HashMap<>();
        if (status != null && !status.isBlank()) {
            where.add("t.status = :status");
            params.put("status", status);
        }
        if (locationId != null) {
            where.add("(t.from_location_id = :loc OR t.to_location_id = :loc)");
            params.put("loc", locationId);
        }
        String filter = where.isEmpty() ? "TRUE" : String.join(" AND ", where);
        long total = jdbc.sql("SELECT count(*) FROM stock_transfer t WHERE " + filter).params(params).query(Long.class).single();
        List<TransferRow> rows = jdbc.sql("""
                        SELECT t.*, lf.name AS from_name, lt.name AS to_name,
                               (SELECT count(*) FROM stock_transfer_line x WHERE x.transfer_id = t.id) AS lines,
                               (SELECT COALESCE(SUM(quantity), 0) FROM stock_transfer_line x WHERE x.transfer_id = t.id) AS units
                        FROM stock_transfer t
                        JOIN location lf ON lf.id = t.from_location_id
                        JOIN location lt ON lt.id = t.to_location_id
                        WHERE %s ORDER BY t.created_at DESC, t.id DESC LIMIT :limit OFFSET :offset
                        """.formatted(filter))
                .params(params).param("limit", size).param("offset", (long) (p - 1) * size)
                .query((rs, n) -> new TransferRow(rs.getLong("id"), rs.getString("transfer_number"),
                        rs.getLong("from_location_id"), rs.getString("from_name"), rs.getLong("to_location_id"),
                        rs.getString("to_name"), rs.getString("status"), rs.getInt("lines"), rs.getInt("units"),
                        rs.getTimestamp("created_at").toInstant(), instant(rs.getTimestamp("sent_at")),
                        instant(rs.getTimestamp("received_at"))))
                .list();
        return new Page<>(rows, p, size, total);
    }

    @Transactional(readOnly = true)
    public TransferView get(long id) {
        var head = jdbc.sql("""
                        SELECT t.*, lf.name AS from_name, lt.name AS to_name,
                               trim(uc.first_name || ' ' || uc.last_name) AS created_name,
                               trim(us.first_name || ' ' || us.last_name) AS sent_name,
                               trim(ur.first_name || ' ' || ur.last_name) AS received_name
                        FROM stock_transfer t
                        JOIN location lf ON lf.id = t.from_location_id
                        JOIN location lt ON lt.id = t.to_location_id
                        LEFT JOIN app_user uc ON uc.id = t.created_by
                        LEFT JOIN app_user us ON us.id = t.sent_by
                        LEFT JOIN app_user ur ON ur.id = t.received_by
                        WHERE t.id = :id
                        """)
                .param("id", id)
                .query((rs, n) -> new Object[] {rs.getString("transfer_number"), rs.getLong("from_location_id"),
                        rs.getString("from_name"), rs.getLong("to_location_id"), rs.getString("to_name"),
                        rs.getString("status"), rs.getString("note"), rs.getString("created_name"),
                        rs.getTimestamp("created_at").toInstant(), rs.getString("sent_name"),
                        instant(rs.getTimestamp("sent_at")), rs.getString("received_name"),
                        instant(rs.getTimestamp("received_at")), rs.getLong("version")})
                .optional().orElseThrow(() -> ApiException.notFound("Transfer"));
        boolean draft = "DRAFT".equals(head[5]);
        List<TransferLine> lines = jdbc.sql("""
                        SELECT x.*, pv.sku, pv.size_label, c.name AS colour_name, p.name AS product_name,
                               (SELECT GREATEST(i.on_hand - i.reserved, 0) FROM inventory i
                                WHERE i.variant_id = x.variant_id AND i.location_id = :from) AS available
                        FROM stock_transfer_line x
                        JOIN product_variant pv ON pv.id = x.variant_id
                        JOIN colourway c ON c.id = pv.colourway_id
                        JOIN product p ON p.id = c.product_id
                        WHERE x.transfer_id = :id ORDER BY p.name, c.position, pv.size_sort, x.id
                        """)
                .param("id", id).param("from", head[1])
                .query((rs, n) -> new TransferLine(rs.getLong("id"), rs.getLong("variant_id"), rs.getString("sku"),
                        rs.getString("product_name"), rs.getString("colour_name"), rs.getString("size_label"),
                        rs.getInt("quantity"), (Integer) rs.getObject("received_quantity"),
                        draft ? Integer.valueOf(rs.getObject("available") == null ? 0 : rs.getInt("available")) : null))
                .list();
        return new TransferView(id, (String) head[0], (Long) head[1], (String) head[2], (Long) head[3], (String) head[4],
                (String) head[5], (String) head[6], lines, (String) head[7], (java.time.Instant) head[8], (String) head[9],
                (java.time.Instant) head[10], (String) head[11], (java.time.Instant) head[12], (Long) head[13]);
    }

    @Transactional
    public long create(TransferInput in, long actorId) {
        checkPlaces(in.fromLocationId(), in.toLocationId());
        checkLines(in.lines());
        String number = "TR-" + jdbc.sql("SELECT nextval('stock_transfer_number_seq')").query(Long.class).single();
        Timestamp now = Timestamp.from(clock.instant());
        long id = jdbc.sql("""
                        INSERT INTO stock_transfer (transfer_number, from_location_id, to_location_id, note, created_by,
                                                    created_at, updated_at)
                        VALUES (:number, :from, :to, :note, :user, :now, :now) RETURNING id
                        """)
                .param("number", number).param("from", in.fromLocationId()).param("to", in.toLocationId())
                .param("note", blankToNull(in.note())).param("user", actorId).param("now", now)
                .query(Long.class).single();
        insertLines(id, in.lines());
        audit.record(actorId, new Change("transfer.create", "transfer", id, "Created transfer " + number, null, snapshot(id)));
        return id;
    }

    @Transactional
    public long update(long id, TransferInput in, long actorId) {
        Head head = lock(id, in.version());
        requireStatus(head, "DRAFT", "Only a draft can be edited.");
        checkPlaces(in.fromLocationId(), in.toLocationId());
        checkLines(in.lines());
        Map<String, Object> before = snapshot(id);
        jdbc.sql("""
                        UPDATE stock_transfer SET from_location_id = :from, to_location_id = :to, note = :note,
                            version = version + 1, updated_at = :now WHERE id = :id
                        """)
                .param("from", in.fromLocationId()).param("to", in.toLocationId()).param("note", blankToNull(in.note()))
                .param("now", Timestamp.from(clock.instant())).param("id", id).update();
        jdbc.sql("DELETE FROM stock_transfer_line WHERE transfer_id = :id").param("id", id).update();
        insertLines(id, in.lines());
        audit.record(actorId, new Change("transfer.update", "transfer", id, "Changed transfer " + head.number(), before, snapshot(id)));
        return id;
    }

    /** Takes every line out of the source. All lines must have enough units available, or nothing moves. */
    @Transactional
    public long send(long id, long version, long actorId) {
        Head head = lock(id, version);
        requireStatus(head, "DRAFT", "This transfer was already sent.");
        boolean placesActive = jdbc.sql("SELECT count(*) = 2 FROM location WHERE id IN (:a, :b) AND active")
                .param("a", head.from()).param("b", head.to()).query(Boolean.class).single();
        if (!placesActive) {
            throw new ApiException(ErrorCode.CONFLICT, "Both locations must be active to send a transfer.");
        }
        List<Object[]> lines = lines(id);
        List<FieldErrorDto> errors = new ArrayList<>();
        // Lock in a fixed order (by size id) so two transfers from the same place never deadlock.
        lines.sort((a, b) -> Long.compare((Long) a[1], (Long) b[1]));
        for (Object[] line : lines) {
            try {
                ledger.change((Long) line[1], head.from(), -(Integer) line[2], Movement.of("TRANSFER_OUT", head.number(), actorId));
            } catch (BelowReservedException e) {
                errors.add(new FieldErrorDto("lines." + line[0], "NotEnoughStock",
                        line[3] + ": only " + e.available() + " available to send."));
            }
        }
        if (!errors.isEmpty()) {
            // Throwing rolls back the lines already taken out.
            throw new ApiException(ErrorCode.OUT_OF_STOCK, "Some sizes do not have enough stock at the source.", errors);
        }
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.sql("""
                        UPDATE stock_transfer SET status = 'IN_TRANSIT', sent_at = :now, sent_by = :user,
                            version = version + 1, updated_at = :now WHERE id = :id
                        """).param("now", now).param("user", actorId).param("id", id).update();
        audit.record(actorId, new Change("transfer.send", "transfer", id, "Sent transfer " + head.number(),
                Map.of("status", "DRAFT"), Map.of("status", "IN_TRANSIT")));
        cache.evictAll();
        return id;
    }

    /** Adds what arrived at the destination; a line received short keeps the difference on record. */
    @Transactional
    public long receive(long id, ReceiveInput in, long actorId) {
        Head head = lock(id, in.version());
        requireStatus(head, "IN_TRANSIT", "Only a transfer in transit can be received.");
        Map<Long, Object[]> lines = new LinkedHashMap<>();
        for (Object[] line : lines(id)) {
            lines.put((Long) line[0], line);
        }
        Map<Long, Integer> received = new HashMap<>();
        List<FieldErrorDto> errors = new ArrayList<>();
        for (ReceiveLine r : in.lines()) {
            Object[] line = lines.get(r.lineId());
            if (line == null) {
                errors.add(new FieldErrorDto("lines." + r.lineId(), "NotFound", "This line is not part of the transfer."));
            } else if (r.quantity() > (Integer) line[2]) {
                errors.add(new FieldErrorDto("lines." + r.lineId(), "TooMany", line[3] + ": at most " + line[2] + " were sent."));
            } else {
                received.put(r.lineId(), r.quantity());
            }
        }
        if (errors.isEmpty() && received.size() != lines.size()) {
            errors.add(new FieldErrorDto("lines", "Missing", "Enter the received quantity of every line."));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some quantities are not valid.", errors);
        }
        int shortBy = 0;
        List<Object[]> ordered = new ArrayList<>(lines.values());
        ordered.sort((a, b) -> Long.compare((Long) a[1], (Long) b[1]));
        for (Object[] line : ordered) {
            int quantity = received.get((Long) line[0]);
            shortBy += (Integer) line[2] - quantity;
            ledger.change((Long) line[1], head.to(), quantity, Movement.of("TRANSFER_IN", head.number(), actorId));
            jdbc.sql("UPDATE stock_transfer_line SET received_quantity = :q WHERE id = :id")
                    .param("q", quantity).param("id", line[0]).update();
        }
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.sql("""
                        UPDATE stock_transfer SET status = 'RECEIVED', received_at = :now, received_by = :user,
                            version = version + 1, updated_at = :now WHERE id = :id
                        """).param("now", now).param("user", actorId).param("id", id).update();
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("status", "RECEIVED");
        after.put("unitsShort", shortBy);
        audit.record(actorId, new Change("transfer.receive", "transfer", id,
                "Received transfer " + head.number() + (shortBy > 0 ? " (" + shortBy + " unit(s) short)" : ""),
                Map.of("status", "IN_TRANSIT"), after));
        cache.evictAll();
        return id;
    }

    /** A draft is simply cancelled; a transfer in transit puts its units back at the source. */
    @Transactional
    public long cancel(long id, long version, long actorId) {
        Head head = lock(id, version);
        if (!"DRAFT".equals(head.status()) && !"IN_TRANSIT".equals(head.status())) {
            throw new ApiException(ErrorCode.CONFLICT, "A received or cancelled transfer cannot be cancelled.");
        }
        if ("IN_TRANSIT".equals(head.status())) {
            List<Object[]> lines = lines(id);
            lines.sort((a, b) -> Long.compare((Long) a[1], (Long) b[1]));
            for (Object[] line : lines) {
                ledger.change((Long) line[1], head.from(), (Integer) line[2],
                        Movement.of("TRANSFER_IN", head.number() + " cancelled", actorId));
            }
            cache.evictAll();
        }
        jdbc.sql("UPDATE stock_transfer SET status = 'CANCELLED', version = version + 1, updated_at = :now WHERE id = :id")
                .param("now", Timestamp.from(clock.instant())).param("id", id).update();
        audit.record(actorId, new Change("transfer.cancel", "transfer", id, "Cancelled transfer " + head.number(),
                Map.of("status", head.status()), Map.of("status", "CANCELLED")));
        return id;
    }

    // ---------------------------------------------------------------------------------------------

    private Head lock(long id, Long version) {
        Head head = jdbc.sql("SELECT * FROM stock_transfer WHERE id = :id FOR UPDATE").param("id", id)
                .query((rs, n) -> new Head(id, rs.getString("transfer_number"), rs.getLong("from_location_id"),
                        rs.getLong("to_location_id"), rs.getString("status"), rs.getLong("version")))
                .optional().orElseThrow(() -> ApiException.notFound("Transfer"));
        if (version == null || version != head.version()) {
            throw new ApiException(ErrorCode.STALE_VERSION, "Someone else changed this transfer since you opened it. Reload and try again.");
        }
        return head;
    }

    private static void requireStatus(Head head, String status, String message) {
        if (!status.equals(head.status())) {
            throw new ApiException(ErrorCode.CONFLICT, message);
        }
    }

    /** [line id, variant id, quantity, sku] */
    private List<Object[]> lines(long id) {
        return new ArrayList<>(jdbc.sql("""
                        SELECT x.id, x.variant_id, x.quantity, pv.sku FROM stock_transfer_line x
                        JOIN product_variant pv ON pv.id = x.variant_id WHERE x.transfer_id = :id ORDER BY x.id
                        """)
                .param("id", id)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getInt(3), rs.getString(4)}).list());
    }

    private void checkPlaces(long from, long to) {
        if (from == to) {
            throw invalid("toLocationId", "Choose a different destination.");
        }
        int active = jdbc.sql("SELECT count(*) FROM location WHERE id IN (:a, :b) AND active")
                .param("a", from).param("b", to).query(Integer.class).single();
        if (active != 2) {
            throw invalid("fromLocationId", "Choose two active locations.");
        }
    }

    void checkLines(List<LineInput> lines) {
        Set<Long> seen = new HashSet<>();
        List<FieldErrorDto> errors = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            if (!seen.add(lines.get(i).variantId())) {
                errors.add(new FieldErrorDto("lines[" + i + "]", "Duplicate", "This size is already on the list."));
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

    private void insertLines(long id, List<LineInput> lines) {
        for (LineInput line : lines) {
            jdbc.sql("INSERT INTO stock_transfer_line (transfer_id, variant_id, quantity) VALUES (:t, :v, :q)")
                    .param("t", id).param("v", line.variantId()).param("q", line.quantity()).update();
        }
    }

    private Map<String, Object> snapshot(long id) {
        Map<String, Object> m = new LinkedHashMap<>();
        jdbc.sql("SELECT from_location_id, to_location_id, note FROM stock_transfer WHERE id = :id").param("id", id)
                .query((rs, n) -> {
                    m.put("fromLocationId", rs.getLong(1));
                    m.put("toLocationId", rs.getLong(2));
                    m.put("note", rs.getString(3));
                    return null;
                }).list();
        Map<String, Integer> lines = new LinkedHashMap<>();
        for (Object[] line : lines(id)) {
            lines.put((String) line[3], (Integer) line[2]);
        }
        m.put("lines", lines);
        return m;
    }

    private static java.time.Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
