package com.blockandsole.auth;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.auth.TokenService.Purpose;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Invites the shop's first administrator (D133). Everyone after that is invited from the admin. Reached only by the
 * set-up command on the server ({@link ShopSetupRunner}), never over HTTP, and refused for good once an
 * administrator is active, so it cannot be used later to take the shop over.
 */
@Service
class FirstAdministratorService {

    private final JdbcClient jdbc;
    private final UserRepository users;
    private final AuthorityService authorities;
    private final RoleAssignmentService roles;
    private final TokenService tokens;
    private final AccountMailer mailer;
    private final PasswordEncoder encoder;
    private final AuthProperties properties;
    private final AuditService audit;
    private final Clock clock;

    FirstAdministratorService(JdbcClient jdbc, UserRepository users, AuthorityService authorities,
                              RoleAssignmentService roles, TokenService tokens, AccountMailer mailer,
                              PasswordEncoder encoder, AuthProperties properties, AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.users = users;
        this.authorities = authorities;
        this.roles = roles;
        this.tokens = tokens;
        this.mailer = mailer;
        this.encoder = encoder;
        this.properties = properties;
        this.audit = audit;
        this.clock = clock;
    }

    /** Sends the invitation, or a new link if this person was invited before. Returns the account's id. */
    @Transactional
    long invite(String rawEmail, String firstName, String lastName) {
        // Same lock as removing administrators: two commands at once take turns.
        jdbc.sql("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtext('role-admin'))) AS l").query(Integer.class).single();
        if (users.countActiveAdmins() > 0) {
            throw new ApiException(ErrorCode.CONFLICT,
                    "The shop already has an administrator. They can invite others under Admin > Staff.");
        }
        String email = rawEmail.trim().toLowerCase(Locale.ROOT);
        Instant now = clock.instant();
        User user = users.findByEmail(email).orElse(null);
        if (user != null && (user.emailVerified() || !user.roles().contains(RoleAssignmentService.ADMIN))) {
            throw new ApiException(ErrorCode.CONFLICT, "An account already uses this email. Use another address.");
        }
        retireOtherInvitations(email, now);
        if (user == null) {
            byte[] secret = new byte[32];
            new SecureRandom().nextBytes(secret);
            // Nobody knows this password: the account is usable only after the link sets a real one.
            user = users.saveAndFlush(User.invited(email, encoder.encode(Base64.getEncoder().encodeToString(secret)),
                    firstName.trim(), lastName.trim(), null, now));
            roles.grant(authorities.permissionsOfRole(RoleAssignmentService.ADMIN), user.id(), RoleAssignmentService.ADMIN);
        } else if (user.status() != UserStatus.INVITED) {
            user.changeStatus(UserStatus.INVITED, null, now);
        }
        users.flush();
        mailer.staffInvitation(user, tokens.issue(user.id(), Purpose.INVITE, properties.inviteTtl()),
                "Your shop's set-up", "administrator");
        audit.record(user.id(), new Change("staff.first-admin", "staff", user.id(),
                "Invited as the first administrator, from the server", null, Map.of("roles", List.of("ADMIN"))));
        return user.id();
    }

    /** A mistyped address must not stay a way in. */
    private void retireOtherInvitations(String email, Instant now) {
        List<Long> others = jdbc.sql("""
                        SELECT u.id FROM app_user u JOIN user_role r ON r.user_id = u.id AND r.role_code = 'ADMIN'
                        WHERE u.status = 'INVITED' AND u.email <> :email
                        """).param("email", email).query(Long.class).list();
        for (long id : others) {
            tokens.retireAll(id, Purpose.INVITE);
            users.findById(id).orElseThrow().changeStatus(UserStatus.DISABLED, "Replaced by another first administrator", now);
        }
    }
}
