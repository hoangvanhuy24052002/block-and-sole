package com.blockandsole.auth;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Component;

/**
 * Turns a user's roles into permission authorities for the session. Access checks use these
 * permissions, never role names (spec section 5).
 * <ul>
 *   <li>Permissions from staff roles apply only after multi-factor sign-in ({@link MfaService}). Until then a
 *       staff account signs in with its customer permissions only.</li>
 *   <li>Some customer permissions need a verified email (D22).</li>
 * </ul>
 */
@Component
class AuthorityService {

    /** Permissions an unverified customer does not get yet. */
    static final Set<String> VERIFIED_ONLY = Set.of("review.write", "rewards.use");

    private final JdbcClient jdbc;

    AuthorityService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record Grant(String permissionCode, boolean isStaff) {
    }

    List<GrantedAuthority> authoritiesFor(long userId, boolean emailVerified, boolean mfaVerified) {
        List<Grant> grants = jdbc.sql("""
                        SELECT DISTINCT rp.permission_code, r.is_staff
                        FROM user_role ur
                        JOIN role r ON r.code = ur.role_code
                        JOIN role_permission rp ON rp.role_code = r.code
                        WHERE ur.user_id = :userId
                        """)
                .param("userId", userId)
                .query(Grant.class)
                .list();
        Set<String> permissions = new TreeSet<>();
        for (Grant grant : grants) {
            if (grant.isStaff() && !mfaVerified) {
                continue;
            }
            if (!emailVerified && VERIFIED_ONLY.contains(grant.permissionCode())) {
                continue;
            }
            permissions.add(grant.permissionCode());
        }
        return permissions.stream().<GrantedAuthority>map(SimpleGrantedAuthority::new).toList();
    }

    /** Every permission granted by a role, for the "cannot grant what you do not have" rule. */
    Set<String> permissionsOfRole(String roleCode) {
        return Set.copyOf(jdbc.sql("SELECT permission_code FROM role_permission WHERE role_code = :role")
                .param("role", roleCode)
                .query(String.class)
                .list());
    }

    /** True when any of the user's roles is a staff role (needs MFA). */
    boolean isStaff(long userId) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM user_role ur JOIN role r ON r.code = ur.role_code
                                       WHERE ur.user_id = :userId AND r.is_staff)
                        """)
                .param("userId", userId)
                .query(Boolean.class)
                .single();
    }

    boolean roleExists(String roleCode) {
        return jdbc.sql("SELECT count(*) FROM role WHERE code = :role")
                .param("role", roleCode)
                .query(Long.class)
                .single() > 0;
    }
}
