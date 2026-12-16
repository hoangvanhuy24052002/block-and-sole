package com.blockandsole.admin;

import com.blockandsole.admin.AuditApi.AuditEntryView;
import com.blockandsole.admin.AuditApi.AuditPage;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.web.RequestIdFilter;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The admin audit log (spec section 14): who did what, when, with the record before and after.
 * Entries are written in the same transaction as the change they describe, so a rolled-back change leaves
 * no entry and a committed one always has one. The table is append-only (V10 trigger); this class never
 * updates or deletes.
 */
@Service
public class AuditService {

    static final ZoneId STORE_ZONE = ZoneId.of("America/Toronto");

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final Clock clock;

    public AuditService(JdbcClient jdbc, ObjectMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    /**
     * One change to record. {@code before} is null for a creation, {@code after} null for a deletion.
     * Snapshots are any JSON-serialisable value (usually a record); never put secrets, passwords or
     * customers' addresses in them.
     */
    public record Change(String action, String entityType, Object entityId, String summary, Object before, Object after) {
    }

    /** Must run inside the transaction that makes the change. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(long actorId, Change change) {
        String actorName = jdbc.sql("SELECT trim(first_name || ' ' || last_name) FROM app_user WHERE id = :id")
                .param("id", actorId).query(String.class).optional()
                .orElseThrow(() -> new IllegalStateException("No user " + actorId));
        jdbc.sql("""
                        INSERT INTO audit_log (occurred_at, actor_id, actor_name, action, entity_type, entity_id, summary,
                                               before_data, after_data, request_id)
                        VALUES (:at, :actor, :name, :action, :type, :entity, :summary,
                                CAST(:before AS jsonb), CAST(:after AS jsonb), :requestId)
                        """)
                .param("at", Timestamp.from(clock.instant()))
                .param("actor", actorId)
                .param("name", truncate(actorName, 130))
                .param("action", change.action())
                .param("type", change.entityType())
                .param("entity", String.valueOf(change.entityId()))
                .param("summary", truncate(change.summary(), 300))
                .param("before", toJson(change.before()))
                .param("after", toJson(change.after()))
                .param("requestId", MDC.get(RequestIdFilter.MDC_KEY))
                .update();
    }

    /** Newest first. Dates are whole days in the store's time zone, both inclusive. */
    @Transactional(readOnly = true)
    public AuditPage search(String entityType, String entityId, Long actorId, LocalDate from, LocalDate to,
                            int page, int pageSize) {
        int p = Math.max(1, page);
        int size = Math.min(100, Math.max(1, pageSize));
        if (from != null && to != null && to.isBefore(from)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "The end date is before the start date.");
        }
        List<String> where = new ArrayList<>();
        Map<String, Object> params = new LinkedHashMap<>();
        if (entityType != null && !entityType.isBlank()) {
            where.add("entity_type = :type");
            params.put("type", entityType);
        }
        if (entityId != null && !entityId.isBlank()) {
            where.add("entity_id = :entity");
            params.put("entity", entityId);
        }
        if (actorId != null) {
            where.add("actor_id = :actor");
            params.put("actor", actorId);
        }
        if (from != null) {
            where.add("occurred_at >= :from");
            params.put("from", Timestamp.from(from.atStartOfDay(STORE_ZONE).toInstant()));
        }
        if (to != null) {
            where.add("occurred_at < :to");
            params.put("to", Timestamp.from(to.plusDays(1).atStartOfDay(STORE_ZONE).toInstant()));
        }
        String filter = where.isEmpty() ? "TRUE" : String.join(" AND ", where);

        List<AuditEntryView> items = jdbc.sql("""
                        SELECT id, occurred_at, actor_id, actor_name, action, entity_type, entity_id, summary,
                               before_data::text AS before_data, after_data::text AS after_data
                        FROM audit_log WHERE %s ORDER BY occurred_at DESC, id DESC LIMIT :limit OFFSET :offset
                        """.formatted(filter))
                .params(params).param("limit", size).param("offset", (long) (p - 1) * size)
                .query(this::view).list();
        long total = jdbc.sql("SELECT count(*) FROM audit_log WHERE " + filter).params(params)
                .query(Long.class).single();
        return new AuditPage(items, p, size, total);
    }

    /** Entity types that have entries, for the filter list. */
    @Transactional(readOnly = true)
    public List<String> entityTypes() {
        return jdbc.sql("SELECT DISTINCT entity_type FROM audit_log ORDER BY entity_type").query(String.class).list();
    }

    private AuditEntryView view(ResultSet rs, int n) throws SQLException {
        return new AuditEntryView(rs.getLong("id"), rs.getTimestamp("occurred_at").toInstant(), rs.getLong("actor_id"),
                rs.getString("actor_name"), rs.getString("action"), rs.getString("entity_type"),
                rs.getString("entity_id"), rs.getString("summary"), parse(rs.getString("before_data")),
                parse(rs.getString("after_data")));
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Audit snapshot is not serialisable", e);
        }
    }

    private JsonNode parse(String text) {
        if (text == null) {
            return null;
        }
        try {
            return json.readTree(text);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored audit snapshot is not JSON", e);
        }
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
