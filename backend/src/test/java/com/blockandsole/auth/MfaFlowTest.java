package com.blockandsole.auth;

import static com.blockandsole.auth.AuthTestSupport.PASSWORD;
import static com.blockandsole.auth.AuthTestSupport.login;
import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static com.blockandsole.auth.AuthTestSupport.subjects;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@IntegrationTest
class MfaFlowTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;

    /** A verified account with only the STAFF role, signed in with its password. */
    private Browser staff(String email) throws Exception {
        Browser browser = new Browser(mvc);
        AuthTestSupport.register(browser, email);
        long id = AuthTestSupport.userId(jdbc, email);
        jdbc.sql("DELETE FROM user_role WHERE user_id = :id").param("id", id).update();
        jdbc.sql("INSERT INTO user_role (user_id, role_code) VALUES (:id, 'STAFF')").param("id", id).update();
        jdbc.sql("UPDATE app_user SET email_verified_at = now() WHERE id = :id").param("id", id).update();
        login(browser, email, PASSWORD, false);
        return browser;
    }

    private ResultActions postJson(Browser browser, String url, String body) throws Exception {
        return browser.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String code(String key, int stepOffset) {
        return Totp.code(Totp.fromBase32(key), Totp.step(Instant.now()) + stepOffset);
    }

    /** Sets up the authenticator; returns the key, the recovery codes and the code used to confirm. */
    private Object[] enrol(Browser browser) throws Exception {
        String key = json.readTree(postJson(browser, "/api/v1/auth/mfa/setup", "{}")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("key").asText();
        String used = code(key, 0);
        JsonNode result = json.readTree(postJson(browser, "/api/v1/auth/mfa/setup/confirm",
                "{\"code\":\"" + used + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.session.user.mfa").value("VERIFIED"))
                .andReturn().getResponse().getContentAsString());
        List<String> codes = new ArrayList<>();
        result.get("codes").forEach(c -> codes.add(c.asText()));
        return new Object[] {key, codes, used};
    }

    @Test
    void customersNeedNoSecondStepAndCannotStartOne() throws Exception {
        Browser customer = new Browser(mvc);
        AuthTestSupport.signUp(customer, jdbc, newEmail());
        customer.perform(get("/api/v1/auth/session")).andExpect(jsonPath("$.user.mfa").value("NOT_REQUIRED"));
        postJson(customer, "/api/v1/auth/mfa/setup", "{}").andExpect(status().isForbidden());
        postJson(customer, "/api/v1/auth/mfa/verify", "{\"code\":\"123456\"}").andExpect(status().isForbidden());
    }

    @Test
    void staffPermissionsArriveOnlyAfterSetUp() throws Exception {
        String email = newEmail();
        Browser browser = staff(email);
        browser.perform(get("/api/v1/auth/session"))
                .andExpect(jsonPath("$.user.mfa").value("SETUP_REQUIRED"))
                .andExpect(jsonPath("$.user.permissions", not(hasItem("stock.view"))));

        String body = postJson(browser, "/api/v1/auth/mfa/setup", "{}").andExpect(status().isOk())
                .andExpect(jsonPath("$.uri").value(org.hamcrest.Matchers.startsWith("otpauth://totp/Block%20%26%20Sole:")))
                .andReturn().getResponse().getContentAsString();
        String key = json.readTree(body).get("key").asText();
        String wrong = code(key, 0).equals("000000") ? "111111" : "000000";
        postJson(browser, "/api/v1/auth/mfa/setup/confirm", "{\"code\":\"" + wrong + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("code"));
        // The session still has no staff permissions.
        browser.perform(get("/api/v1/auth/session")).andExpect(jsonPath("$.user.mfa").value("SETUP_REQUIRED"));

        postJson(browser, "/api/v1/auth/mfa/setup/confirm", "{\"code\":\"" + code(key, 0) + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.codes.length()").value(MfaService.RECOVERY_CODES))
                .andExpect(jsonPath("$.session.user.permissions", hasItem("stock.view")));
        browser.perform(get("/api/v1/auth/session"))
                .andExpect(jsonPath("$.user.mfa").value("VERIFIED"))
                .andExpect(jsonPath("$.user.permissions", hasItem("stock.view")));
        assertThat(subjects(jdbc, email)).contains("Two-step sign-in is on");

        // The secret is stored encrypted, not as the key the app shows.
        String stored = jdbc.sql("SELECT secret_ciphertext FROM user_mfa WHERE user_id = :id")
                .param("id", AuthTestSupport.userId(jdbc, email)).query(String.class).single();
        assertThat(stored).doesNotContain(key);
    }

    @Test
    void laterSignInsNeedAFreshCodeOrARecoveryCode() throws Exception {
        String email = newEmail();
        Object[] enrolled = enrol(staff(email));
        String key = (String) enrolled[0];
        @SuppressWarnings("unchecked")
        List<String> recovery = (List<String>) enrolled[1];

        Browser second = new Browser(mvc);
        login(second, email, PASSWORD, false);
        second.perform(get("/api/v1/auth/session"))
                .andExpect(jsonPath("$.user.mfa").value("CODE_REQUIRED"))
                .andExpect(jsonPath("$.user.permissions", not(hasItem("stock.view"))));
        // The code used at set-up cannot be replayed (the exact code: the clock may have moved to a new step).
        postJson(second, "/api/v1/auth/mfa/verify", "{\"code\":\"" + enrolled[2] + "\"}")
                .andExpect(status().isBadRequest());
        // An enrolled account cannot connect another authenticator without passing the step first.
        postJson(second, "/api/v1/auth/mfa/setup", "{}").andExpect(status().isForbidden());
        postJson(second, "/api/v1/auth/mfa/verify", "{\"code\":\"" + code(key, 1) + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.mfa").value("VERIFIED"))
                .andExpect(jsonPath("$.user.permissions", hasItem("stock.view")));

        Browser third = new Browser(mvc);
        login(third, email, PASSWORD, false);
        postJson(third, "/api/v1/auth/mfa/verify", "{\"recoveryCode\":\"" + recovery.get(0).toUpperCase() + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.mfa").value("VERIFIED"));
        assertThat(subjects(jdbc, email)).contains("A recovery code was used");
        third.perform(get("/api/v1/auth/mfa")).andExpect(jsonPath("$.recoveryCodesLeft").value(9));

        Browser fourth = new Browser(mvc);
        login(fourth, email, PASSWORD, false);
        postJson(fourth, "/api/v1/auth/mfa/verify", "{\"recoveryCode\":\"" + recovery.get(0) + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("recoveryCode"));
    }

    @Test
    void newRecoveryCodesReplaceTheOldOnes() throws Exception {
        String email = newEmail();
        Browser browser = staff(email);
        @SuppressWarnings("unchecked")
        List<String> old = (List<String>) enrol(browser)[1];
        String fresh = postJson(browser, "/api/v1/auth/mfa/recovery-codes", "{}").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(fresh).doesNotContain(old.get(0));

        Browser other = new Browser(mvc);
        login(other, email, PASSWORD, false);
        postJson(other, "/api/v1/auth/mfa/verify", "{\"recoveryCode\":\"" + old.get(1) + "\"}")
                .andExpect(status().isBadRequest());
        postJson(other, "/api/v1/auth/mfa/recovery-codes", "{}").andExpect(status().isForbidden());
    }

    @Test
    void guessingCodesIsRateLimited() throws Exception {
        String email = newEmail();
        enrol(staff(email));
        // A second browser: the limit is per account, not per session.
        Browser other = new Browser(mvc);
        login(other, email, PASSWORD, false);
        for (int i = 0; i < MfaService.VERIFY_PER_USER.max(); i++) {
            postJson(other, "/api/v1/auth/mfa/verify", "{\"recoveryCode\":\"wrong-code" + i + "\"}")
                    .andExpect(status().isBadRequest());
        }
        postJson(other, "/api/v1/auth/mfa/verify", "{\"recoveryCode\":\"wrong-again\"}")
                .andExpect(status().isTooManyRequests());
    }
}
