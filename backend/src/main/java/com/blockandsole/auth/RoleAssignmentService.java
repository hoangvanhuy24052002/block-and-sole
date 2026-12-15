package com.blockandsole.auth;

import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import java.time.Clock;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Grants and removes roles under the spec's rules (section 5): the actor needs {@code staff.manage},
 * nobody can grant a permission they do not hold, and the last active ADMIN cannot lose the role.
 * The staff screens that call this arrive in Phase 9.
 */
@Service
public class RoleAssignmentService {

    public static final String ADMIN = "ADMIN";

    private final UserRepository users;
    private final AuthorityService authorities;
    private final JdbcClient jdbc;
    private final Clock clock;

    RoleAssignmentService(UserRepository users, AuthorityService authorities, JdbcClient jdbc, Clock clock) {
        this.users = users;
        this.authorities = authorities;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** {@code actorPermissions} are the permissions of the actor's current session. */
    @Transactional
    public void grant(Set<String> actorPermissions, long userId, String roleCode) {
        requireRole(roleCode);
        requireCanManage(actorPermissions);
        Set<String> needed = authorities.permissionsOfRole(roleCode);
        if (!actorPermissions.containsAll(needed)) {
            throw new ApiException(ErrorCode.ACCESS_DENIED,
                    "You can't give a role with permissions you don't have yourself.");
        }
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("Account"));
        user.grantRole(roleCode, clock.instant());
    }

    @Transactional
    public void revoke(Set<String> actorPermissions, long userId, String roleCode) {
        requireRole(roleCode);
        requireCanManage(actorPermissions);
        if (!actorPermissions.containsAll(authorities.permissionsOfRole(roleCode))) {
            throw new ApiException(ErrorCode.ACCESS_DENIED,
                    "You can't remove a role with permissions you don't have yourself.");
        }
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("Account"));
        if (ADMIN.equals(roleCode) && user.roles().contains(ADMIN)) {
            // Serialises admin removals, so two at once cannot both pass the count.
            jdbc.sql("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtext('role-admin'))) AS l").query(Integer.class).single();
            if (user.status() == UserStatus.ACTIVE && users.countActiveAdmins() <= 1) {
                throw new ApiException(ErrorCode.CONFLICT, "The last active administrator can't be removed.");
            }
        }
        user.revokeRole(roleCode, clock.instant());
    }

    private void requireRole(String roleCode) {
        if (!authorities.roleExists(roleCode)) {
            throw ApiException.notFound("Role");
        }
    }

    private static void requireCanManage(Set<String> actorPermissions) {
        if (!actorPermissions.contains("staff.manage")) {
            throw new ApiException(ErrorCode.ACCESS_DENIED, "You do not have permission to do this.");
        }
    }
}
