package com.blockandsole.auth;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

@IntegrationTest
class RoleAssignmentServiceTest {

    @Autowired
    RoleAssignmentService roles;

    @Autowired
    AuthorityService authorities;

    @Autowired
    UserRepository users;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MockMvc mvc;

    private long newUser() throws Exception {
        String email = newEmail();
        AuthTestSupport.register(new Browser(mvc), email);
        return AuthTestSupport.userId(jdbc, email);
    }

    private Set<String> rolesOf(long userId) {
        return Set.copyOf(jdbc.sql("SELECT role_code FROM user_role WHERE user_id = :id")
                .param("id", userId).query(String.class).list());
    }

    private ErrorCode codeOf(Runnable action) {
        try {
            action.run();
            return null;
        } catch (ApiException e) {
            return e.code();
        }
    }

    @Test
    void anAdminCanGiveAnyRole() throws Exception {
        long user = newUser();
        roles.grant(authorities.permissionsOfRole("ADMIN"), user, "ORDER_MANAGER");
        assertThat(rolesOf(user)).contains("CUSTOMER", "ORDER_MANAGER");
    }

    @Test
    void nobodyCanGrantPermissionsTheyDoNotHave() throws Exception {
        long user = newUser();
        Set<String> inventoryManagerWhoCanManageStaff = new java.util.HashSet<>(authorities.permissionsOfRole("INVENTORY_MANAGER"));
        inventoryManagerWhoCanManageStaff.add("staff.manage");

        assertThat(codeOf(() -> roles.grant(inventoryManagerWhoCanManageStaff, user, "ADMIN")))
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(codeOf(() -> roles.grant(authorities.permissionsOfRole("ORDER_MANAGER"), user, "STAFF")))
                .isEqualTo(ErrorCode.ACCESS_DENIED);
        assertThat(rolesOf(user)).containsExactly("CUSTOMER");
    }

    @Test
    void theLastActiveAdminCannotBeRemoved() throws Exception {
        Set<String> admin = authorities.permissionsOfRole("ADMIN");
        // Make sure exactly one active admin exists for this test.
        jdbc.sql("DELETE FROM user_role WHERE role_code = 'ADMIN'").update();
        long first = newUser();
        roles.grant(admin, first, "ADMIN");

        assertThatThrownBy(() -> roles.revoke(admin, first, "ADMIN"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code()).isEqualTo(ErrorCode.CONFLICT);

        long second = newUser();
        roles.grant(admin, second, "ADMIN");
        roles.revoke(admin, first, "ADMIN");
        assertThat(rolesOf(first)).doesNotContain("ADMIN");
        assertThat(users.countActiveAdmins()).isEqualTo(1);
    }

    @Test
    void unknownRolesAreRefused() throws Exception {
        long user = newUser();
        assertThat(codeOf(() -> roles.grant(authorities.permissionsOfRole("ADMIN"), user, "OWNER")))
                .isEqualTo(ErrorCode.NOT_FOUND);
    }
}
