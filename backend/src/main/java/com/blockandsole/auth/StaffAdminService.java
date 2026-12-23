package com.blockandsole.auth;

import com.blockandsole.admin.AuditApi.AuditPage;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.admin.AuditService;
import com.blockandsole.auth.PeopleAdminApi.InviteInput;
import com.blockandsole.auth.PeopleAdminApi.Page;
import com.blockandsole.auth.PeopleAdminApi.RoleView;
import com.blockandsole.auth.PeopleAdminApi.StaffInput;
import com.blockandsole.auth.PeopleAdminApi.StaffRow;
import com.blockandsole.auth.PeopleAdminApi.Store;
import com.blockandsole.auth.TokenService.Purpose;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Staff accounts (spec sections 5 and 14): invite by email (owner's choice: a 7-day link to choose a
 * password), roles, assigned store, disable and enable, and each person's activity from the audit log.
 * <ul>
 *   <li>Everything needs {@code staff.manage}. Nobody can give or take a role with permissions they do not
 *       hold, and the last active administrator cannot lose the role or be disabled.</li>
 *   <li>Nobody changes their own roles or status here, so an admin cannot lock themselves out by accident.</li>
 *   <li>Role and status changes end the person's sessions: permissions are read at sign-in.</li>
 *   <li>Store staff (role STAFF) need an active store; it limits their pickup queue and stock lookup.</li>
 * </ul>
 */
@Service
public class StaffAdminService {

    private static final Logger log = LoggerFactory.getLogger(StaffAdminService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final UserRepository users;
    private final AuthorityService authorities;
    private final RoleAssignmentService roleAssignments;
    private final TokenService tokens;
    private final AccountMailer mailer;
    private final SessionManager sessions;
    private final PasswordEncoder encoder;
    private final AuthProperties properties;
    private final AuditService audit;
    private final Clock clock;

    StaffAdminService(JdbcClient jdbc, UserRepository users, AuthorityService authorities,
                      RoleAssignmentService roleAssignments, TokenService tokens, AccountMailer mailer,
                      SessionManager sessions, PasswordEncoder encoder, AuthProperties properties, AuditService audit,
                      Clock clock) {
        this.jdbc = jdbc;
        this.users = users;
        this.authorities = authorities;
        this.roleAssignments = roleAssignments;
        this.tokens = tokens;
        this.mailer = mailer;
        this.sessions = sessions;
        this.encoder = encoder;
        this.properties = properties;
        this.audit = audit;
        this.clock = clock;
    }

    private static final String ROW_SQL = """
            SELECT u.id, u.first_name, u.last_name, u.email, u.status, u.status_reason, u.last_login_at, u.created_at,
                   u.version, l.id AS store_id, l.code AS store_code, l.name AS store_name,
                   (SELECT array_agg(ur.role_code ORDER BY ur.role_code) FROM user_role ur WHERE ur.user_id = u.id) AS roles,
                   EXISTS (SELECT 1 FROM user_mfa m WHERE m.user_id = u.id AND m.confirmed_at IS NOT NULL) AS two_step,
                   (SELECT max(t.expires_at) FROM user_token t WHERE t.user_id = u.id AND t.purpose = 'INVITE'
                        AND t.used_at IS NULL AND t.expires_at > now()) AS invite_expires
            FROM app_user u LEFT JOIN location l ON l.id = u.assigned_location_id
            WHERE EXISTS (SELECT 1 FROM user_role ur JOIN role r ON r.code = ur.role_code
                          WHERE ur.user_id = u.id AND r.is_staff)
            """;

    @Transactional(readOnly = true)
    public Page<StaffRow> list(String q, String status, int page, int pageSize) {
        int p = Math.max(1, page);
        int size = Math.min(100, Math.max(1, pageSize));
        StringBuilder where = new StringBuilder();
        Map<String, Object> params = new HashMap<>();
        if (q != null && !q.isBlank()) {
            where.append(" AND (u.email ILIKE :q OR (u.first_name || ' ' || u.last_name) ILIKE :q)");
            params.put("q", "%" + q.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        if (status != null && !status.isBlank()) {
            if (!Set.of("ACTIVE", "INVITED", "DISABLED").contains(status)) {
                throw new ApiException(ErrorCode.MALFORMED_REQUEST, "Status is ACTIVE, INVITED or DISABLED.");
            }
            where.append(" AND u.status = :status");
            params.put("status", status);
        }
        long self = CurrentUser.id();
        long total = jdbc.sql("SELECT count(*) FROM (" + ROW_SQL + where + ") x").params(params).query(Long.class).single();
        List<StaffRow> rows = jdbc.sql(ROW_SQL + where + " ORDER BY u.status = 'DISABLED', lower(u.last_name), lower(u.first_name), u.id"
                        + " LIMIT :limit OFFSET :offset")
                .params(params).param("limit", size).param("offset", (p - 1L) * size)
                .query((rs, n) -> row(rs, self)).list();
        return new Page<>(rows, p, size, total);
    }

    @Transactional(readOnly = true)
    public StaffRow get(long id) {
        long self = CurrentUser.id();
        return jdbc.sql(ROW_SQL + " AND u.id = :id").param("id", id).query((rs, n) -> row(rs, self)).optional()
                .orElseThrow(() -> ApiException.notFound("Staff member"));
    }

    private static StaffRow row(java.sql.ResultSet rs, long self) throws java.sql.SQLException {
        java.sql.Array roles = rs.getArray("roles");
        Long storeId = (Long) rs.getObject("store_id");
        Timestamp last = rs.getTimestamp("last_login_at");
        Timestamp invite = rs.getTimestamp("invite_expires");
        return new StaffRow(rs.getLong("id"), rs.getString("first_name"), rs.getString("last_name"), rs.getString("email"),
                rs.getString("status"), rs.getString("status_reason"),
                roles == null ? List.of() : List.of((String[]) roles.getArray()),
                storeId == null ? null : new Store(storeId, rs.getString("store_code"), rs.getString("store_name")),
                rs.getBoolean("two_step"), last == null ? null : last.toInstant(),
                rs.getTimestamp("created_at").toInstant(),
                "INVITED".equals(rs.getString("status")) && invite != null ? invite.toInstant() : null,
                rs.getLong("id") == self, rs.getLong("version"));
    }

    /** Staff roles with their permissions, and whether the signed-in admin may give them. */
    @Transactional(readOnly = true)
    public List<RoleView> roles() {
        Set<String> mine = CurrentUser.permissions();
        Map<String, List<String>> perms = new HashMap<>();
        jdbc.sql("SELECT role_code, permission_code FROM role_permission ORDER BY permission_code")
                .query((rs, n) -> perms.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(rs.getString(2)))
                .list();
        return jdbc.sql("SELECT code, name, description FROM role WHERE is_staff ORDER BY CASE code WHEN 'ADMIN' THEN 9 ELSE 1 END, name")
                .query((rs, n) -> {
                    List<String> p = perms.getOrDefault(rs.getString("code"), List.of());
                    return new RoleView(rs.getString("code"), rs.getString("name"), rs.getString("description"), p,
                            mine.containsAll(p));
                })
                .list();
    }

    // --- invite ---------------------------------------------------------------------------------

    @Transactional
    public StaffRow invite(InviteInput in) {
        long actorId = CurrentUser.id();
        Set<String> mine = CurrentUser.permissions();
        String email = in.email().trim().toLowerCase(Locale.ROOT);
        List<String> roles = checkRoles(in.roles());
        Long storeId = checkStore(roles, in.storeId());
        if (users.findByEmail(email).isPresent()) {
            throw new ApiException(ErrorCode.CONFLICT, "Check the highlighted fields.", List.of(new FieldErrorDto("email",
                    "Taken", "An account already uses this email. Staff need their own work email.")));
        }
        Instant now = clock.instant();
        byte[] secret = new byte[32];
        RANDOM.nextBytes(secret);
        // Nobody knows this password: the account is usable only after the invitation link sets a real one.
        User user = User.invited(email, encoder.encode(Base64.getEncoder().encodeToString(secret)),
                in.firstName().trim(), in.lastName().trim(), actorId, now);
        user.assignStore(storeId, now);
        user = users.saveAndFlush(user);
        for (String role : roles) {
            roleAssignments.grant(mine, user.id(), role);
        }
        users.flush();
        sendInvitation(user, roles, actorId);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("email", email);
        after.put("roles", roles);
        after.put("storeId", storeId);
        audit.record(actorId, new Change("staff.invite", "staff", user.id(), "Invited " + user.firstName() + " "
                + user.lastName() + " (" + String.join(", ", roles) + ")", null, after));
        log.info("Staff account {} invited by {}", user.id(), actorId);
        return get(user.id());
    }

    /** Sends a new link (the old one stops working). Only while the invitation is open. */
    @Transactional
    public StaffRow resendInvitation(long id) {
        long actorId = CurrentUser.id();
        User user = staff(id);
        if (user.status() != UserStatus.INVITED) {
            throw new ApiException(ErrorCode.CONFLICT, "This person already accepted the invitation.");
        }
        sendInvitation(user, List.copyOf(new TreeSet<>(user.roles())), actorId);
        audit.record(actorId, new Change("staff.reinvite", "staff", id, "Sent a new invitation to " + user.firstName()
                + " " + user.lastName(), null, null));
        return get(id);
    }

    private void sendInvitation(User user, List<String> roles, long actorId) {
        String inviter = jdbc.sql("SELECT first_name || ' ' || last_name FROM app_user WHERE id = :id").param("id", actorId)
                .query(String.class).single();
        List<String> names = jdbc.sql("SELECT name FROM role WHERE code IN (:codes) ORDER BY name").param("codes", roles)
                .query(String.class).list();
        String token = tokens.issue(user.id(), Purpose.INVITE, properties.inviteTtl());
        mailer.staffInvitation(user, token, inviter, String.join(" and ", names).toLowerCase(Locale.ROOT));
    }

    // --- change ---------------------------------------------------------------------------------

    @Transactional
    public StaffRow update(long id, StaffInput in) {
        long actorId = CurrentUser.id();
        Set<String> mine = CurrentUser.permissions();
        notSelf(id, actorId);
        User user = staff(id);
        if (user.version() != in.version()) {
            throw new ApiException(ErrorCode.STALE_VERSION, "Someone changed this staff member since you opened it. Reload and try again.");
        }
        List<String> roles = checkRoles(in.roles());
        Long storeId = checkStore(roles, in.storeId());
        Set<String> before = new TreeSet<>(user.roles());
        Long storeBefore = user.assignedLocationId();
        for (String role : before) {
            if (!roles.contains(role)) {
                roleAssignments.revoke(mine, id, role);
            }
        }
        for (String role : roles) {
            if (!before.contains(role)) {
                roleAssignments.grant(mine, id, role);
            }
        }
        user = staff(id);
        user.assignStore(storeId, clock.instant());
        users.flush();
        boolean rolesChanged = !before.equals(new TreeSet<>(roles));
        if (rolesChanged) {
            sessions.endSessions(id, null);
        }
        Map<String, Object> was = new LinkedHashMap<>();
        was.put("roles", before);
        was.put("storeId", storeBefore);
        Map<String, Object> now = new LinkedHashMap<>();
        now.put("roles", new TreeSet<>(roles));
        now.put("storeId", storeId);
        audit.record(actorId, new Change("staff.update", "staff", id, "Changed access of " + user.firstName() + " "
                + user.lastName(), was, now));
        return get(id);
    }

    /** Switches a staff account off: sign-in stops and open sessions end. An open invitation stops working. */
    @Transactional
    public StaffRow disable(long id, String reason) {
        long actorId = CurrentUser.id();
        notSelf(id, actorId);
        User user = staff(id);
        if (user.status() == UserStatus.DISABLED) {
            throw new ApiException(ErrorCode.CONFLICT, "This account is already disabled.");
        }
        if (user.roles().contains(RoleAssignmentService.ADMIN) && user.status() == UserStatus.ACTIVE) {
            jdbc.sql("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtext('role-admin'))) AS l").query(Integer.class).single();
            if (users.countActiveAdmins() <= 1) {
                throw new ApiException(ErrorCode.CONFLICT, "The last active administrator can't be disabled.");
            }
        }
        String was = user.status().name();
        user.changeStatus(UserStatus.DISABLED, reason.trim(), clock.instant());
        users.flush();
        tokens.retireAll(id, Purpose.INVITE);
        sessions.endSessions(id, null);
        audit.record(actorId, new Change("staff.disable", "staff", id, "Disabled " + user.firstName() + " "
                + user.lastName() + ": " + reason.trim(), Map.of("status", was), Map.of("status", "DISABLED")));
        log.info("Staff account {} disabled by {}", id, actorId);
        return get(id);
    }

    /** Switches a disabled account back on. Someone who never accepted the invitation goes back to invited. */
    @Transactional
    public StaffRow enable(long id) {
        long actorId = CurrentUser.id();
        notSelf(id, actorId);
        User user = staff(id);
        if (user.status() != UserStatus.DISABLED) {
            throw new ApiException(ErrorCode.CONFLICT, "This account isn't disabled.");
        }
        UserStatus next = user.emailVerified() ? UserStatus.ACTIVE : UserStatus.INVITED;
        user.changeStatus(next, null, clock.instant());
        users.flush();
        audit.record(actorId, new Change("staff.enable", "staff", id, "Enabled " + user.firstName() + " " + user.lastName(),
                Map.of("status", "DISABLED"), Map.of("status", next.name())));
        return get(id);
    }

    /**
     * For someone who lost their phone and recovery codes (D149): takes the authenticator away, so their next
     * sign-in asks them to set up a new one. The password stays; sessions end, and the person is told by email.
     */
    @Transactional
    public StaffRow resetTwoStep(long id, String reason) {
        long actorId = CurrentUser.id();
        notSelf(id, actorId);
        User user = staff(id);
        List<String> theirs = jdbc.sql("SELECT DISTINCT permission_code FROM role_permission WHERE role_code IN (:roles)")
                .param("roles", user.roles()).query(String.class).list();
        if (!CurrentUser.permissions().containsAll(theirs)) {
            throw new ApiException(ErrorCode.ACCESS_DENIED, "This person has permissions you don't have. Ask an administrator.");
        }
        int removed = jdbc.sql("DELETE FROM user_mfa WHERE user_id = :u").param("u", id).update();
        if (removed == 0) {
            throw new ApiException(ErrorCode.CONFLICT, "This person hasn't set up two-step sign-in.");
        }
        jdbc.sql("DELETE FROM user_recovery_code WHERE user_id = :u").param("u", id).update();
        sessions.endSessions(id, null);
        mailer.mfaReset(user);
        audit.record(actorId, new Change("staff.two-step-reset", "staff", id, "Reset two-step sign-in of "
                + user.firstName() + " " + user.lastName() + ": " + reason.trim(), null, null));
        log.info("Two-step sign-in of staff account {} reset by {}", id, actorId);
        return get(id);
    }

    /** What this person did, from the audit log. */
    @Transactional(readOnly = true)
    public AuditPage activity(long id, int page) {
        staff(id);
        return audit.search(null, null, id, null, null, page, 20);
    }

    // --- rules ----------------------------------------------------------------------------------

    private User staff(long id) {
        User user = users.findById(id).orElseThrow(() -> ApiException.notFound("Staff member"));
        if (!authorities.isStaff(id)) {
            throw ApiException.notFound("Staff member");
        }
        return user;
    }

    private static void notSelf(long id, long actorId) {
        if (id == actorId) {
            throw new ApiException(ErrorCode.CONFLICT, "You can't change your own access. Ask another administrator.");
        }
    }

    private List<String> checkRoles(List<String> requested) {
        List<String> roles = List.copyOf(new LinkedHashSet<>(requested));
        Set<String> staffRoles = Set.copyOf(jdbc.sql("SELECT code FROM role WHERE is_staff").query(String.class).list());
        for (String role : roles) {
            if (!staffRoles.contains(role)) {
                throw invalid("roles", "Choose staff roles only.");
            }
        }
        return roles;
    }

    private Long checkStore(List<String> roles, Long storeId) {
        if (storeId == null) {
            if (roles.contains("STAFF")) {
                throw invalid("storeId", "Store staff need a store.");
            }
            return null;
        }
        boolean store = jdbc.sql("SELECT EXISTS (SELECT 1 FROM location WHERE id = :id AND active AND type = 'STORE')")
                .param("id", storeId).query(Boolean.class).single();
        if (!store) {
            throw invalid("storeId", "Choose an open store.");
        }
        return storeId;
    }

    static ApiException invalid(String field, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "Check the highlighted fields.",
                List.of(new FieldErrorDto(field, "Invalid", message)));
    }
}
