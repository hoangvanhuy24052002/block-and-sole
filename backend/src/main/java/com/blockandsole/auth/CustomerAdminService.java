package com.blockandsole.auth;

import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.admin.AuditService;
import com.blockandsole.auth.PeopleAdminApi.Address;
import com.blockandsole.auth.PeopleAdminApi.CustomerOrder;
import com.blockandsole.auth.PeopleAdminApi.CustomerRow;
import com.blockandsole.auth.PeopleAdminApi.CustomerView;
import com.blockandsole.auth.PeopleAdminApi.Note;
import com.blockandsole.auth.PeopleAdminApi.Page;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Customer accounts for staff with {@code customer.manage} (spec section 14): search, profile, addresses,
 * order history, internal notes, and suspend with a reason. Suspending ends the customer's sessions and
 * stops sign-in; their orders are not touched. Staff accounts are managed on the staff screen, not here.
 */
@Service
public class CustomerAdminService {

    private static final Logger log = LoggerFactory.getLogger(CustomerAdminService.class);

    /** A customer: has the CUSTOMER role and no staff role. A deleted account has no roles left; staff can't delete theirs. */
    private static final String CUSTOMER = """
            (u.status = 'DELETED' OR EXISTS (SELECT 1 FROM user_role ur WHERE ur.user_id = u.id AND ur.role_code = 'CUSTOMER')
            AND NOT EXISTS (SELECT 1 FROM user_role ur JOIN role r ON r.code = ur.role_code
                            WHERE ur.user_id = u.id AND r.is_staff))""";

    /** Paid orders count; what was refunded is taken off. Unpaid checkouts are left out. */
    private static final String STATS = """
            (SELECT count(*) FROM customer_order o WHERE o.user_id = u.id AND o.paid_at IS NOT NULL) AS orders,
            (SELECT COALESCE(SUM(o.total - o.refunded_total), 0) FROM customer_order o
                WHERE o.user_id = u.id AND o.paid_at IS NOT NULL) AS spent,
            (SELECT COALESCE(SUM(o.refunded_total), 0) FROM customer_order o WHERE o.user_id = u.id) AS refunded,
            (SELECT max(o.created_at) FROM customer_order o WHERE o.user_id = u.id AND o.paid_at IS NOT NULL) AS last_order""";

    private final JdbcClient jdbc;
    private final UserRepository users;
    private final SessionManager sessions;
    private final AuditService audit;
    private final Clock clock;

    CustomerAdminService(JdbcClient jdbc, UserRepository users, SessionManager sessions, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.users = users;
        this.sessions = sessions;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Page<CustomerRow> list(String q, String status, int page, int pageSize) {
        int p = Math.max(1, page);
        int size = Math.min(100, Math.max(1, pageSize));
        StringBuilder where = new StringBuilder(CUSTOMER);
        Map<String, Object> params = new HashMap<>();
        if (q != null && !q.isBlank()) {
            where.append(" AND (u.email ILIKE :q OR (u.first_name || ' ' || u.last_name) ILIKE :q)");
            params.put("q", "%" + q.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        if (status != null && !status.isBlank()) {
            if (!Set.of("ACTIVE", "SUSPENDED", "DELETED").contains(status)) {
                throw new ApiException(ErrorCode.MALFORMED_REQUEST, "Status is ACTIVE, SUSPENDED or DELETED.");
            }
            where.append(" AND u.status = :status");
            params.put("status", status);
        } else {
            where.append(" AND u.status <> 'DELETED'"); // empty placeholders, shown only when asked for
        }
        long total = jdbc.sql("SELECT count(*) FROM app_user u WHERE " + where).params(params).query(Long.class).single();
        List<CustomerRow> rows = jdbc.sql("SELECT u.*, " + STATS + " FROM app_user u WHERE " + where
                        + " ORDER BY u.created_at DESC, u.id DESC LIMIT :limit OFFSET :offset")
                .params(params).param("limit", size).param("offset", (p - 1L) * size)
                .query((rs, n) -> {
                    Timestamp last = rs.getTimestamp("last_order");
                    return new CustomerRow(rs.getLong("id"), rs.getString("first_name"), rs.getString("last_name"),
                            rs.getString("email"), rs.getString("status"), rs.getTimestamp("email_verified_at") != null,
                            rs.getInt("orders"), rs.getBigDecimal("spent"), last == null ? null : last.toInstant(),
                            rs.getTimestamp("created_at").toInstant());
                })
                .list();
        return new Page<>(rows, p, size, total);
    }

    @Transactional(readOnly = true)
    public CustomerView get(long id) {
        requireCustomer(id);
        List<Address> addresses = jdbc.sql("""
                        SELECT * FROM user_address WHERE user_id = :id ORDER BY is_default DESC, id
                        """)
                .param("id", id)
                .query((rs, n) -> {
                    List<String> lines = new ArrayList<>();
                    if (rs.getString("company") != null && !rs.getString("company").isBlank()) {
                        lines.add(rs.getString("company"));
                    }
                    lines.add(rs.getString("line1"));
                    if (rs.getString("line2") != null && !rs.getString("line2").isBlank()) {
                        lines.add(rs.getString("line2"));
                    }
                    lines.add(rs.getString("city") + ", " + rs.getString("province") + " " + rs.getString("postal_code"));
                    return new Address(rs.getString("first_name") + " " + rs.getString("last_name"), lines,
                            rs.getString("phone"), rs.getBoolean("is_default"));
                })
                .list();
        List<CustomerOrder> orders = jdbc.sql("""
                        SELECT order_number, status, payment_status, total, refunded_total, created_at FROM customer_order
                        WHERE user_id = :id AND NOT ((status = 'EXPIRED' OR replaced) AND paid_at IS NULL)
                        ORDER BY created_at DESC, id DESC LIMIT 20
                        """)
                .param("id", id)
                .query((rs, n) -> new CustomerOrder(rs.getString("order_number"), rs.getString("status"),
                        rs.getString("payment_status"), rs.getBigDecimal("total"), rs.getBigDecimal("refunded_total"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
        List<Note> notes = jdbc.sql("""
                        SELECT n.id, n.body, n.created_at, u.first_name || ' ' || u.last_name AS author
                        FROM customer_note n LEFT JOIN app_user u ON u.id = n.author_id WHERE n.user_id = :id
                        ORDER BY n.created_at DESC, n.id DESC
                        """)
                .param("id", id)
                .query((rs, n) -> new Note(rs.getLong("id"), rs.getString("body"), rs.getString("author"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
        boolean seeOrders = CurrentUser.has("order.view");
        return jdbc.sql("SELECT u.*, p.phone, " + STATS + " " + """
                         FROM app_user u LEFT JOIN customer_profile p ON p.user_id = u.id WHERE u.id = :id""")
                .param("id", id)
                .query((rs, n) -> {
                    Timestamp changed = rs.getTimestamp("status_changed_at");
                    Timestamp login = rs.getTimestamp("last_login_at");
                    return new CustomerView(rs.getLong("id"), rs.getString("first_name"), rs.getString("last_name"),
                            rs.getString("email"), rs.getString("phone"), rs.getString("status"),
                            rs.getString("status_reason"), changed == null ? null : changed.toInstant(),
                            rs.getTimestamp("email_verified_at") != null, rs.getTimestamp("created_at").toInstant(),
                            login == null ? null : login.toInstant(), rs.getInt("orders"), rs.getBigDecimal("spent"),
                            rs.getBigDecimal("refunded"), addresses, orders, notes, seeOrders);
                })
                .single();
    }

    /** Pauses the account with a reason staff can read later. Sign-in stops and open sessions end. */
    @Transactional
    public CustomerView suspend(long id, String reason) {
        long actorId = CurrentUser.id();
        User user = existing(id);
        if (user.status() != UserStatus.ACTIVE) {
            throw new ApiException(ErrorCode.CONFLICT, "This account is already suspended.");
        }
        user.changeStatus(UserStatus.SUSPENDED, reason.trim(), clock.instant());
        users.flush();
        sessions.endSessions(id, null);
        audit.record(actorId, new Change("customer.suspend", "customer", id, "Suspended " + user.firstName() + " "
                + user.lastName() + ": " + reason.trim(), Map.of("status", "ACTIVE"), Map.of("status", "SUSPENDED")));
        log.info("Customer {} suspended by {}", id, actorId);
        return get(id);
    }

    @Transactional
    public CustomerView reinstate(long id) {
        long actorId = CurrentUser.id();
        User user = requireCustomer(id);
        if (user.status() != UserStatus.SUSPENDED) {
            throw new ApiException(ErrorCode.CONFLICT, "This account isn't suspended.");
        }
        user.changeStatus(UserStatus.ACTIVE, null, clock.instant());
        users.flush();
        audit.record(actorId, new Change("customer.reinstate", "customer", id, "Reinstated " + user.firstName() + " "
                + user.lastName(), Map.of("status", "SUSPENDED"), Map.of("status", "ACTIVE")));
        return get(id);
    }

    @Transactional
    public CustomerView note(long id, String body) {
        long actorId = CurrentUser.id();
        existing(id);
        jdbc.sql("INSERT INTO customer_note (user_id, body, author_id) VALUES (:u, :b, :a)")
                .param("u", id).param("b", body.trim()).param("a", actorId).update();
        return get(id);
    }

    /** A customer who still has their account. */
    private User existing(long id) {
        User user = requireCustomer(id);
        if (user.status() == UserStatus.DELETED) {
            throw new ApiException(ErrorCode.CONFLICT, "This customer deleted their account.");
        }
        return user;
    }

    private User requireCustomer(long id) {
        boolean customer = jdbc.sql("SELECT EXISTS (SELECT 1 FROM app_user u WHERE u.id = :id AND " + CUSTOMER + ")")
                .param("id", id).query(Boolean.class).single();
        if (!customer) {
            throw ApiException.notFound("Customer");
        }
        return users.findById(id).orElseThrow(() -> ApiException.notFound("Customer"));
    }
}
