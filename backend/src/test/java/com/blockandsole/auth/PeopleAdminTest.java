package com.blockandsole.auth;

import static com.blockandsole.auth.AuthTestSupport.PASSWORD;
import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Staff invitations, roles, stores and disabling; customer search, notes and suspension (Phase 9). */
@IntegrationTest
class PeopleAdminTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;

    Browser admin;
    long adminId;
    long store;

    @BeforeEach
    void setUp() throws Exception {
        admin = new Browser(mvc);
        adminId = AuthTestSupport.signInStaff(admin, jdbc, newEmail(), "ADMIN");
        store = jdbc.sql("""
                        INSERT INTO location (code, name, type, ships_online, city, province)
                        VALUES (:c, 'People Store', 'STORE', FALSE, 'Toronto', 'ON') RETURNING id""")
                .param("c", "ST-P" + UUID.randomUUID().toString().substring(0, 6).toUpperCase()).query(Long.class).single();
    }

    private JsonNode call(Browser b, MockHttpServletRequestBuilder request, String body, int expected) throws Exception {
        String text = b.perform(request.contentType(MediaType.APPLICATION_JSON).content(body == null ? "{}" : body))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return text.isEmpty() ? null : json.readTree(text);
    }

    private JsonNode invite(String email, String roles, Long storeId, int expected) throws Exception {
        return call(admin, post("/api/v1/admin/staff/invitations"), """
                {"email":"%s","firstName":"Riley","lastName":"Chen","roles":%s,"storeId":%s}"""
                .formatted(email, roles, storeId), expected);
    }

    private int login(String email, String password) throws Exception {
        return new Browser(mvc).perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password)))
                .andReturn().getResponse().getStatus();
    }

    @Test
    void anInvitedStaffMemberChoosesAPasswordFromTheEmail() throws Exception {
        String email = newEmail();
        JsonNode invited = invite(email.toUpperCase(), "[\"STAFF\"]", store, 201);
        assertThat(invited.get("status").asString()).isEqualTo("INVITED");
        assertThat(invited.get("email").asString()).isEqualTo(email);
        assertThat(invited.at("/store/id").asLong()).isEqualTo(store);
        assertThat(invited.get("inviteExpiresAt").isNull()).isFalse();
        long id = invited.get("id").asLong();
        String token = AuthTestSupport.tokenFromLatestEmail(jdbc, email, "invited");

        // Not usable until accepted; the reset link is not a way in either.
        assertThat(login(email, PASSWORD)).isEqualTo(401);

        call(new Browser(mvc), post("/api/v1/auth/invitations/accept"),
                "{\"token\":\"%s\",\"password\":\"short\"}".formatted(token), 400);
        call(new Browser(mvc), post("/api/v1/auth/invitations/accept"),
                "{\"token\":\"%s\",\"password\":\"%s\"}".formatted(token, PASSWORD), 204);
        assertThat(jdbc.sql("SELECT status FROM app_user WHERE id = :id").param("id", id).query(String.class).single())
                .isEqualTo("ACTIVE");
        assertThat(call(new Browser(mvc), post("/api/v1/auth/invitations/accept"),
                "{\"token\":\"%s\",\"password\":\"%s\"}".formatted(token, PASSWORD), 400).get("code").asString())
                .isEqualTo("TOKEN_INVALID");

        // Signing in works; staff permissions wait for two-step set-up, as for every staff account.
        Browser person = new Browser(mvc);
        AuthTestSupport.login(person, email, PASSWORD, false);
        person.perform(get("/api/v1/auth/session")).andExpect(status().isOk())
                .andExpect(jsonPath("$.user.mfa").value("SETUP_REQUIRED"));

        admin.perform(get("/api/v1/admin/staff").param("q", email)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.items[0].roles[0]").value("STAFF"));
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE action = 'staff.invite' AND entity_id = :id")
                .param("id", String.valueOf(id)).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void invitationsFollowTheRules() throws Exception {
        long warehouse = jdbc.sql("""
                        INSERT INTO location (code, name, type, ships_online) VALUES (:c, 'People Warehouse', 'WAREHOUSE', FALSE)
                        RETURNING id""")
                .param("c", "WH-P" + UUID.randomUUID().toString().substring(0, 6).toUpperCase()).query(Long.class).single();
        assertThat(invite(newEmail(), "[\"STAFF\"]", null, 400).at("/errors/0/field").asString()).isEqualTo("storeId");
        assertThat(invite(newEmail(), "[\"STAFF\"]", warehouse, 400).at("/errors/0/field").asString()).isEqualTo("storeId");
        assertThat(invite(newEmail(), "[\"CUSTOMER\"]", null, 400).at("/errors/0/field").asString()).isEqualTo("roles");
        String taken = newEmail();
        invite(taken, "[\"ORDER_MANAGER\"]", null, 201);
        assertThat(invite(taken, "[\"ORDER_MANAGER\"]", null, 409).at("/errors/0/field").asString()).isEqualTo("email");

        // A new link replaces the old one while the invitation is open.
        long id = AuthTestSupport.userId(jdbc, taken);
        String first = AuthTestSupport.tokenFromLatestEmail(jdbc, taken, "invited");
        call(admin, post("/api/v1/admin/staff/" + id + "/invitation"), null, 200);
        String second = AuthTestSupport.tokenFromLatestEmail(jdbc, taken, "invited");
        assertThat(second).isNotEqualTo(first);
        call(new Browser(mvc), post("/api/v1/auth/invitations/accept"),
                "{\"token\":\"%s\",\"password\":\"%s\"}".formatted(first, PASSWORD), 400);

        // Nobody gives a role with permissions they do not hold themselves.
        jdbc.sql("INSERT INTO role (code, name, description, is_staff) VALUES ('PEOPLE_TEST', 'People', 'Test', TRUE) ON CONFLICT DO NOTHING").update();
        jdbc.sql("INSERT INTO role_permission (role_code, permission_code) VALUES ('PEOPLE_TEST', 'staff.manage') ON CONFLICT DO NOTHING").update();
        Browser hr = new Browser(mvc);
        AuthTestSupport.signInStaff(hr, jdbc, newEmail(), "PEOPLE_TEST");
        hr.perform(get("/api/v1/admin/staff/roles")).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.code == 'ORDER_MANAGER')].grantable").value(hasItem(false)));
        call(hr, post("/api/v1/admin/staff/invitations"), """
                {"email":"%s","firstName":"A","lastName":"B","roles":["ORDER_MANAGER"]}""".formatted(newEmail()), 403);

        // Inventory managers cannot manage staff at all.
        Browser keeper = new Browser(mvc);
        AuthTestSupport.signInStaff(keeper, jdbc, newEmail(), "INVENTORY_MANAGER");
        keeper.perform(get("/api/v1/admin/staff")).andExpect(status().isForbidden());
    }

    @Test
    void changingAccessEndsTheirSessionsAndDisablingStopsSignIn() throws Exception {
        Browser person = new Browser(mvc);
        String email = newEmail();
        long id = AuthTestSupport.signInStaff(person, jdbc, email, "ORDER_MANAGER");
        person.perform(get("/api/v1/admin/orders")).andExpect(status().isOk());
        JsonNode row = call(admin, get("/api/v1/admin/staff/" + id), null, 200);
        long version = row.get("version").asLong();

        JsonNode changed = call(admin, put("/api/v1/admin/staff/" + id),
                "{\"roles\":[\"STAFF\"],\"storeId\":%d,\"version\":%d}".formatted(store, version), 200);
        assertThat(changed.get("roles").toString()).isEqualTo("[\"STAFF\"]");
        assertThat(changed.at("/store/id").asLong()).isEqualTo(store);
        person.perform(get("/api/v1/auth/session")).andExpect(jsonPath("$.authenticated").value(false));
        // An old version is refused.
        assertThat(call(admin, put("/api/v1/admin/staff/" + id),
                "{\"roles\":[\"ORDER_MANAGER\"],\"version\":%d}".formatted(version), 409).get("code").asString())
                .isEqualTo("STALE_VERSION");
        // Nobody changes their own access.
        JsonNode me = call(admin, get("/api/v1/admin/staff/" + adminId), null, 200);
        assertThat(me.get("self").asBoolean()).isTrue();
        call(admin, put("/api/v1/admin/staff/" + adminId),
                "{\"roles\":[\"STAFF\"],\"storeId\":%d,\"version\":%d}".formatted(store, me.get("version").asLong()), 409);
        call(admin, post("/api/v1/admin/staff/" + adminId + "/disable"), "{\"reason\":\"Testing\"}", 409);

        // Disabled: sign-in refused. Enabled again: back in.
        Browser again = new Browser(mvc);
        AuthTestSupport.login(again, email, PASSWORD, false);
        JsonNode disabled = call(admin, post("/api/v1/admin/staff/" + id + "/disable"), "{\"reason\":\"Left the company\"}", 200);
        assertThat(disabled.get("status").asString()).isEqualTo("DISABLED");
        assertThat(disabled.get("statusReason").asString()).isEqualTo("Left the company");
        again.perform(get("/api/v1/auth/session")).andExpect(jsonPath("$.authenticated").value(false));
        assertThat(login(email, PASSWORD)).isEqualTo(403);
        assertThat(call(admin, post("/api/v1/admin/staff/" + id + "/enable"), null, 200).get("status").asString()).isEqualTo("ACTIVE");
        assertThat(login(email, PASSWORD)).isEqualTo(200);

        // An invitation disabled and enabled again is still an invitation.
        long invited = invite(newEmail(), "[\"ORDER_MANAGER\"]", null, 201).get("id").asLong();
        call(admin, post("/api/v1/admin/staff/" + invited + "/disable"), "{\"reason\":\"Wrong person\"}", 200);
        assertThat(call(admin, post("/api/v1/admin/staff/" + invited + "/enable"), null, 200).get("status").asString())
                .isEqualTo("INVITED");

        // Each person's activity comes from the audit log.
        call(admin, get("/api/v1/admin/staff/" + adminId + "/activity"), null, 200);
        admin.perform(get("/api/v1/admin/staff/" + adminId + "/activity")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].action").value(hasItem("staff.disable")));
    }

    @Test
    void staffFindCustomersAddNotesAndSuspendWithAReason() throws Exception {
        Browser customer = new Browser(mvc);
        String email = newEmail();
        long id = AuthTestSupport.signUpVerified(customer, jdbc, email);
        String staffEmail = newEmail();
        AuthTestSupport.signInStaff(new Browser(mvc), jdbc, staffEmail, "ORDER_MANAGER");

        admin.perform(get("/api/v1/admin/customers").param("q", email)).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].orders").value(0));
        admin.perform(get("/api/v1/admin/customers").param("q", staffEmail)).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
        admin.perform(get("/api/v1/admin/customers/" + AuthTestSupport.userId(jdbc, staffEmail)))
                .andExpect(status().isNotFound());

        JsonNode noted = call(admin, post("/api/v1/admin/customers/" + id + "/notes"), "{\"body\":\"Prefers pickup\"}", 201);
        assertThat(noted.at("/notes/0/body").asString()).isEqualTo("Prefers pickup");

        assertThat(call(admin, post("/api/v1/admin/customers/" + id + "/suspend"), "{\"reason\":\"\"}", 400).get("code").asString())
                .isEqualTo("VALIDATION_FAILED");
        JsonNode suspended = call(admin, post("/api/v1/admin/customers/" + id + "/suspend"),
                "{\"reason\":\"Repeated chargebacks\"}", 200);
        assertThat(suspended.get("status").asString()).isEqualTo("SUSPENDED");
        assertThat(suspended.get("statusReason").asString()).isEqualTo("Repeated chargebacks");
        customer.perform(get("/api/v1/auth/session")).andExpect(jsonPath("$.authenticated").value(false));
        assertThat(login(email, PASSWORD)).isEqualTo(403);
        admin.perform(get("/api/v1/admin/customers").param("status", "SUSPENDED").param("pageSize", "100"))
                .andExpect(jsonPath("$.items[*].id").value(hasItem((int) id)));

        assertThat(call(admin, post("/api/v1/admin/customers/" + id + "/reinstate"), null, 200).get("status").asString())
                .isEqualTo("ACTIVE");
        assertThat(login(email, PASSWORD)).isEqualTo(200);
        admin.perform(get("/api/v1/admin/customers").param("status", "SUSPENDED").param("pageSize", "100"))
                .andExpect(jsonPath("$.items[*].id").value(not(hasItem((int) id))));

        // Order managers have no customer screen.
        Browser manager = new Browser(mvc);
        AuthTestSupport.signInStaff(manager, jdbc, newEmail(), "ORDER_MANAGER");
        manager.perform(get("/api/v1/admin/customers")).andExpect(status().isForbidden());
    }

    @Test
    void deletedCustomersCanBeFoundButNoLongerChanged() throws Exception {
        Browser customer = new Browser(mvc);
        long id = AuthTestSupport.signUpVerified(customer, jdbc, newEmail());
        call(customer, post("/api/v1/account/delete"), "{\"password\":\"%s\",\"confirm\":\"DELETE\"}".formatted(PASSWORD), 204);
        admin.perform(get("/api/v1/admin/customers").param("status", "DELETED").param("pageSize", "100"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[*].id").value(hasItem((int) id)));
        assertThat(call(admin, get("/api/v1/admin/customers/" + id), null, 200).get("status").asString()).isEqualTo("DELETED");
        // The normal list stays free of empty placeholders, and nobody writes notes about a person who left.
        admin.perform(get("/api/v1/admin/customers").param("pageSize", "100"))
                .andExpect(jsonPath("$.items[*].id").value(not(hasItem((int) id))));
        call(admin, post("/api/v1/admin/customers/" + id + "/notes"), "{\"body\":\"Called again\"}", 409);
        call(admin, post("/api/v1/admin/customers/" + id + "/suspend"), "{\"reason\":\"Testing\"}", 409);
    }

    @Test
    void anAdministratorHelpsSomeoneWhoLostTheirPhoneAndCodes() throws Exception {
        Browser person = new Browser(mvc);
        String email = newEmail();
        long id = AuthTestSupport.signInStaff(person, jdbc, email, "ORDER_MANAGER");
        call(admin, post("/api/v1/admin/staff/" + id + "/two-step/reset"), "{\"reason\":\"\"}", 400);
        call(admin, post("/api/v1/admin/staff/" + adminId + "/two-step/reset"), "{\"reason\":\"Testing\"}", 409);
        JsonNode row = call(admin, post("/api/v1/admin/staff/" + id + "/two-step/reset"), "{\"reason\":\"Lost phone, checked in person\"}", 200);
        assertThat(row.get("twoStep").asBoolean()).isFalse();
        call(admin, post("/api/v1/admin/staff/" + id + "/two-step/reset"), "{\"reason\":\"Again\"}", 409);

        // Signed out everywhere, told by email, and the next sign-in asks for a new authenticator.
        person.perform(get("/api/v1/auth/session")).andExpect(jsonPath("$.authenticated").value(false));
        assertThat(AuthTestSupport.subjects(jdbc, email)).contains("Two-step sign-in was reset");
        assertThat(jdbc.sql("SELECT count(*) FROM user_recovery_code WHERE user_id = :u").param("u", id).query(Integer.class).single()).isZero();
        Browser again = new Browser(mvc);
        AuthTestSupport.login(again, email, PASSWORD, false);
        again.perform(get("/api/v1/auth/session")).andExpect(jsonPath("$.user.mfa").value("SETUP_REQUIRED"));
        again.perform(get("/api/v1/admin/orders")).andExpect(status().isForbidden());
        admin.perform(get("/api/v1/admin/staff/" + adminId + "/activity"))
                .andExpect(jsonPath("$.items[*].action").value(hasItem("staff.two-step-reset")));
    }
}
