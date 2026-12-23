package com.blockandsole.support;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import com.blockandsole.support.AttachmentStore.Checked;
import com.blockandsole.support.SupportApi.AdminEvent;
import com.blockandsole.support.SupportApi.AdminMessage;
import com.blockandsole.support.SupportApi.AdminPage;
import com.blockandsole.support.SupportApi.AdminRow;
import com.blockandsole.support.SupportApi.AdminView;
import com.blockandsole.support.SupportApi.AttachmentView;
import com.blockandsole.support.SupportApi.Counts;
import com.blockandsole.support.SupportApi.StaffRef;
import com.blockandsole.support.SupportApi.StoreRef;
import com.blockandsole.support.SupportApi.TicketUpdate;
import com.blockandsole.support.Tickets.Facts;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The staff support inbox (D97): every staff member with {@code support.manage} sees every ticket and can filter
 * by store. Replies go to the customer by email; internal notes never do. Every change is in the ticket history
 * and the audit log.
 */
@Service
public class SupportAdminService {

    private final JdbcClient jdbc;
    private final Tickets tickets;
    private final AuditService audit;

    SupportAdminService(JdbcClient jdbc, Tickets tickets, AuditService audit) {
        this.jdbc = jdbc;
        this.tickets = tickets;
        this.audit = audit;
    }

    /** Filters for the inbox; null means any. {@code assigned}: "me", "none" or null. */
    public record Filter(String status, String category, String priority, Long storeId, String assigned, String q) {
    }

    @Transactional(readOnly = true)
    public AdminPage list(Filter f, long me, int page, int pageSize) {
        StringBuilder where = new StringBuilder("WHERE TRUE");
        Map<String, Object> p = new HashMap<>();
        if ("ACTIVE".equals(f.status())) {
            where.append(" AND t.status IN ('OPEN', 'WAITING_ON_US', 'WAITING_ON_CUSTOMER')");
        } else if (f.status() != null) {
            where.append(" AND t.status = :status");
            p.put("status", f.status());
        }
        if (f.category() != null) {
            where.append(" AND t.category = :cat");
            p.put("cat", f.category());
        }
        if (f.priority() != null) {
            where.append(" AND t.priority = :prio");
            p.put("prio", f.priority());
        }
        if (f.storeId() != null) {
            where.append(" AND t.location_id = :store");
            p.put("store", f.storeId());
        }
        if ("me".equals(f.assigned())) {
            where.append(" AND t.assigned_to = :me");
            p.put("me", me);
        } else if ("none".equals(f.assigned())) {
            where.append(" AND t.assigned_to IS NULL");
        }
        if (f.q() != null && !f.q().isBlank()) {
            where.append(" AND (t.ticket_number = :exact OR t.order_number = :exact OR lower(t.subject) LIKE :like"
                    + " OR lower(COALESCE(u.email, t.email)) = :lower)");
            String q = f.q().strip();
            p.put("exact", q.toUpperCase(Locale.ROOT));
            p.put("lower", q.toLowerCase(Locale.ROOT));
            p.put("like", "%" + q.toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        String from = """
                FROM support_ticket t LEFT JOIN app_user u ON u.id = t.user_id
                LEFT JOIN location l ON l.id = t.location_id LEFT JOIN app_user s ON s.id = t.assigned_to
                """;
        var query = jdbc.sql("""
                SELECT t.ticket_number, t.subject, t.category, t.priority, t.status, t.guest, t.created_at, t.last_message_at,
                       COALESCE(trim(u.first_name || ' ' || u.last_name), t.name) AS customer, COALESCE(u.email, t.email) AS email,
                       l.id AS store_id, l.name AS store_name, l.city AS store_city,
                       s.id AS staff_id, trim(s.first_name || ' ' || s.last_name) AS staff_name
                """ + from + where + """
                 ORDER BY CASE t.priority WHEN 'URGENT' THEN 0 WHEN 'HIGH' THEN 1 WHEN 'NORMAL' THEN 2 ELSE 3 END,
                          t.last_message_at DESC, t.id DESC
                 LIMIT :limit OFFSET :offset
                """);
        var count = jdbc.sql("SELECT count(*) " + from + where);
        for (var e : p.entrySet()) {
            query = query.param(e.getKey(), e.getValue());
            count = count.param(e.getKey(), e.getValue());
        }
        List<AdminRow> items = query.param("limit", pageSize).param("offset", (page - 1L) * pageSize)
                .query((rs, n) -> new AdminRow(rs.getString("ticket_number"), rs.getString("subject"), rs.getString("category"),
                        rs.getString("priority"), rs.getString("status"), rs.getString("customer"), rs.getString("email"),
                        rs.getBoolean("guest"), store(rs), staff(rs), rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("last_message_at").toInstant()))
                .list();
        return new AdminPage(items, page, pageSize, count.query(Long.class).single());
    }

    private static StoreRef store(ResultSet rs) throws SQLException {
        long id = rs.getLong("store_id");
        return rs.wasNull() ? null : new StoreRef(id, rs.getString("store_name"), rs.getString("store_city"));
    }

    private static StaffRef staff(ResultSet rs) throws SQLException {
        long id = rs.getLong("staff_id");
        return rs.wasNull() ? null : new StaffRef(id, rs.getString("staff_name"));
    }

    @Transactional(readOnly = true)
    public Counts counts() {
        Map<String, Long> c = new HashMap<>();
        jdbc.sql("SELECT status, count(*) AS n FROM support_ticket GROUP BY status")
                .query((rs, n) -> c.put(rs.getString("status"), rs.getLong("n"))).list();
        return new Counts(c.getOrDefault("OPEN", 0L), c.getOrDefault("WAITING_ON_US", 0L),
                c.getOrDefault("WAITING_ON_CUSTOMER", 0L), c.getOrDefault("RESOLVED", 0L), c.getOrDefault("CLOSED", 0L));
    }

    long id(String number) {
        return jdbc.sql("SELECT id FROM support_ticket WHERE ticket_number = :n")
                .param("n", number.strip().toUpperCase(Locale.ROOT)).query(Long.class).optional()
                .orElseThrow(() -> ApiException.notFound("Ticket"));
    }

    @Transactional(readOnly = true)
    public AdminView get(String number) {
        return view(id(number));
    }

    private AdminView view(long id) {
        Facts t = tickets.facts(id, false);
        Map<Long, List<AttachmentView>> files = tickets.attachments(id);
        List<AdminMessage> messages = jdbc.sql("""
                        SELECT m.id, m.author_type, m.internal, m.body, m.created_at,
                               trim(u.first_name || ' ' || u.last_name) AS author
                        FROM support_message m LEFT JOIN app_user u ON u.id = m.author_id
                        WHERE m.ticket_id = :t ORDER BY m.id
                        """)
                .param("t", id)
                .query((rs, n) -> {
                    boolean staff = "STAFF".equals(rs.getString("author_type"));
                    String author = rs.getString("author") != null ? rs.getString("author") : staff ? "Staff" : t.name();
                    return new AdminMessage(rs.getLong("id"), staff, rs.getBoolean("internal"), author, rs.getString("body"),
                            rs.getTimestamp("created_at").toInstant(), files.getOrDefault(rs.getLong("id"), List.of()));
                })
                .list();
        List<AdminEvent> history = jdbc.sql("""
                        SELECT e.event, e.from_value, e.to_value, e.created_at, trim(u.first_name || ' ' || u.last_name) AS by,
                               (u.id = t.user_id) AS customer
                        FROM support_event e JOIN support_ticket t ON t.id = e.ticket_id LEFT JOIN app_user u ON u.id = e.actor_id
                        WHERE e.ticket_id = :t ORDER BY e.id
                        """)
                .param("t", id)
                .query((rs, n) -> new AdminEvent(rs.getString("event"), rs.getString("from_value"), rs.getString("to_value"),
                        rs.getString("by"), rs.getTimestamp("created_at").toInstant()))
                .list();
        var row = jdbc.sql("""
                        SELECT t.created_at, t.resolved_at, COALESCE(trim(u.first_name || ' ' || u.last_name), t.name) AS customer,
                               s.id AS staff_id, trim(s.first_name || ' ' || s.last_name) AS staff_name
                        FROM support_ticket t LEFT JOIN app_user u ON u.id = t.user_id LEFT JOIN app_user s ON s.id = t.assigned_to
                        WHERE t.id = :t
                        """)
                .param("t", id)
                .query((rs, n) -> new Object[] {rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("resolved_at") == null ? null : rs.getTimestamp("resolved_at").toInstant(),
                        rs.getString("customer"), staff(rs)})
                .single();
        return new AdminView(t.number(), t.subject(), t.category(), t.priority(), t.status(), (String) row[2], t.email(),
                t.guest(), t.guest() ? null : t.userId(), t.orderNumber(), tickets.store(t.locationId()), (StaffRef) row[3],
                (java.time.Instant) row[0], (java.time.Instant) row[1], messages, history, staffMembers(),
                allStores(), t.version());
    }

    /** Staff who can answer tickets, for the assignment list. */
    private List<StaffRef> staffMembers() {
        return jdbc.sql("""
                        SELECT DISTINCT u.id, trim(u.first_name || ' ' || u.last_name) AS name
                        FROM app_user u JOIN user_role ur ON ur.user_id = u.id
                        JOIN role_permission rp ON rp.role_code = ur.role_code AND rp.permission_code = 'support.manage'
                        JOIN role r ON r.code = ur.role_code AND r.is_staff
                        WHERE u.status = 'ACTIVE' ORDER BY name
                        """)
                .query((rs, n) -> new StaffRef(rs.getLong("id"), rs.getString("name"))).list();
    }

    private List<StoreRef> allStores() {
        return jdbc.sql("SELECT id, name, city FROM location WHERE type = 'STORE' AND active ORDER BY province, city, name")
                .query((rs, n) -> new StoreRef(rs.getLong("id"), rs.getString("name"), rs.getString("city"))).list();
    }

    // --- replying --------------------------------------------------------------------------------

    @Transactional
    public AdminView reply(String number, String message, boolean internal, List<Checked> attachments, long actorId) {
        long id = id(number);
        Facts t = tickets.facts(id, true);
        tickets.addMessage(id, "STAFF", actorId, message, internal, attachments);
        if (internal) {
            tickets.event(id, "NOTE", null, null, actorId);
            audit.record(actorId, new Change("support.note", "support_ticket", t.number(),
                    "Added an internal note to " + t.number(), null, null));
        } else {
            tickets.event(id, "STAFF_REPLY", null, null, actorId);
            if (!"CLOSED".equals(t.status())) {
                tickets.setStatus(t, "WAITING_ON_CUSTOMER", actorId);
            }
            String staffName = jdbc.sql("SELECT first_name FROM app_user WHERE id = :u").param("u", actorId)
                    .query(String.class).single();
            tickets.emailReply(t, staffName, message);
            audit.record(actorId, new Change("support.reply", "support_ticket", t.number(),
                    "Replied to " + t.number(), null, null));
        }
        return view(id);
    }

    // --- changing --------------------------------------------------------------------------------

    @Transactional
    public AdminView update(String number, TicketUpdate in, long actorId) {
        long id = id(number);
        Facts t = tickets.facts(id, true);
        if (in.version() != t.version()) {
            throw new ApiException(ErrorCode.STALE_VERSION, "Someone else changed this ticket since you opened it. Reload and try again.");
        }
        Map<String, Object> before = new LinkedHashMap<>();
        Map<String, Object> after = new LinkedHashMap<>();
        if (in.priority() != null && !in.priority().equals(t.priority())) {
            jdbc.sql("UPDATE support_ticket SET priority = :p WHERE id = :id").param("p", in.priority()).param("id", id).update();
            tickets.event(id, "PRIORITY", t.priority(), in.priority(), actorId);
            before.put("priority", t.priority());
            after.put("priority", in.priority());
        }
        if (in.assignedTo() != null) {
            Long to = in.assignedTo() == 0 ? null : in.assignedTo();
            if (!java.util.Objects.equals(to, t.assignedTo())) {
                if (to != null && staffMembers().stream().noneMatch(s -> s.id() == to)) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choose a staff member who answers tickets.",
                            List.of(new FieldErrorDto("assignedTo", "INVALID", "Choose a staff member who answers tickets.")));
                }
                jdbc.sql("UPDATE support_ticket SET assigned_to = :a WHERE id = :id")
                        .param("a", to, java.sql.Types.BIGINT).param("id", id).update();
                tickets.event(id, "ASSIGNED", name(t.assignedTo()), name(to), actorId);
                before.put("assignedTo", t.assignedTo());
                after.put("assignedTo", to);
            }
        }
        if (in.storeId() != null) {
            Long to = in.storeId() == 0 ? null : in.storeId();
            if (!java.util.Objects.equals(to, t.locationId())) {
                if (to != null && allStores().stream().noneMatch(s -> s.id() == to)) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choose a store.",
                            List.of(new FieldErrorDto("storeId", "INVALID", "Choose a store.")));
                }
                jdbc.sql("UPDATE support_ticket SET location_id = :l WHERE id = :id")
                        .param("l", to, java.sql.Types.BIGINT).param("id", id).update();
                tickets.event(id, "STORE", storeName(t.locationId()), storeName(to), actorId);
                before.put("storeId", t.locationId());
                after.put("storeId", to);
            }
        }
        if (in.status() != null && !in.status().equals(t.status())) {
            tickets.setStatus(t, in.status(), actorId);
            before.put("status", t.status());
            after.put("status", in.status());
            if ("RESOLVED".equals(in.status())) {
                tickets.emailResolved(t);
            }
        }
        if (!after.isEmpty()) {
            jdbc.sql("UPDATE support_ticket SET version = version + 1, updated_at = now() WHERE id = :id")
                    .param("id", id).update();
            audit.record(actorId, new Change("support.update", "support_ticket", t.number(),
                    "Changed " + String.join(", ", after.keySet()) + " of " + t.number(), before, after));
        }
        return view(id);
    }

    private String name(Long userId) {
        if (userId == null) {
            return null;
        }
        return jdbc.sql("SELECT trim(first_name || ' ' || last_name) FROM app_user WHERE id = :u").param("u", userId)
                .query(String.class).optional().orElse(null);
    }

    private String storeName(Long id) {
        StoreRef s = tickets.store(id);
        return s == null ? null : s.name();
    }

    @Transactional(readOnly = true)
    public Tickets.File attachment(String number, long attachmentId) {
        return tickets.file(id(number), attachmentId, true);
    }
}
