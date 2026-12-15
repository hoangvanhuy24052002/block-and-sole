package com.blockandsole.auth;

import static com.blockandsole.auth.AuthTestSupport.PASSWORD;
import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static com.blockandsole.auth.AuthTestSupport.subjects;
import static com.blockandsole.auth.AuthTestSupport.tokenFromLatestEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@IntegrationTest
class EmailChangeTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;

    private ResultActions request(Browser browser, String newEmail, String password) throws Exception {
        return browser.perform(post("/api/v1/account/email").contentType(MediaType.APPLICATION_JSON)
                .content("{\"newEmail\":\"%s\",\"currentPassword\":\"%s\"}".formatted(newEmail, password)));
    }

    private ResultActions confirm(Browser browser, String token) throws Exception {
        return browser.perform(post("/api/v1/auth/email/confirm").contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\"}"));
    }

    @Test
    void theNewAddressMustBeConfirmedBeforeItIsUsed() throws Exception {
        String oldEmail = newEmail();
        String newEmail = newEmail();
        Browser browser = new Browser(mvc);
        long id = AuthTestSupport.signUp(browser, jdbc, oldEmail);

        request(browser, newEmail.toUpperCase(), PASSWORD).andExpect(status().isAccepted());
        assertThat(subjects(jdbc, newEmail)).containsExactly("Confirm your new email for Block & Sole");
        assertThat(subjects(jdbc, oldEmail)).contains("A change of email was requested");
        // Nothing changes yet.
        assertThat(jdbc.sql("SELECT email FROM app_user WHERE id = :id").param("id", id).query(String.class).single())
                .isEqualTo(oldEmail);

        String token = tokenFromLatestEmail(jdbc, newEmail, "Confirm your new email");
        // Opened on another device: no session needed.
        confirm(new Browser(mvc), token).andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT email FROM app_user WHERE id = :id").param("id", id).query(String.class).single())
                .isEqualTo(newEmail);
        assertThat(subjects(jdbc, oldEmail)).contains("Your Block & Sole email was changed");
        confirm(new Browser(mvc), token).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));

        Browser fresh = new Browser(mvc);
        AuthTestSupport.login(fresh, newEmail, PASSWORD, false);
        fresh.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(oldEmail, PASSWORD)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void needsTheCurrentPasswordAndANewAddress() throws Exception {
        String email = newEmail();
        Browser browser = new Browser(mvc);
        AuthTestSupport.signUp(browser, jdbc, email);
        request(browser, newEmail(), "Wrong-password-123").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("currentPassword"));
        request(browser, email, PASSWORD).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("newEmail"));
        new Browser(mvc).perform(post("/api/v1/account/email").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newEmail\":\"x@example.com\",\"currentPassword\":\"x\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void anAddressInUseGetsANoticeAndNoLink() throws Exception {
        String taken = newEmail();
        AuthTestSupport.register(new Browser(mvc), taken);
        Browser browser = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.signUp(browser, jdbc, email);

        // Same answer as for a free address.
        request(browser, taken, PASSWORD).andExpect(status().isAccepted());
        assertThat(subjects(jdbc, taken)).contains("This email already has a Block & Sole account");
        assertThat(jdbc.sql("SELECT count(*) FROM user_token WHERE purpose = 'CHANGE_EMAIL' AND new_email = :e")
                .param("e", taken).query(Long.class).single()).isZero();
    }

    @Test
    void aLinkStopsWorkingIfTheAddressWasTakenMeanwhile() throws Exception {
        String wanted = newEmail();
        Browser browser = new Browser(mvc);
        AuthTestSupport.signUp(browser, jdbc, newEmail());
        request(browser, wanted, PASSWORD).andExpect(status().isAccepted());
        String token = tokenFromLatestEmail(jdbc, wanted, "Confirm your new email");

        AuthTestSupport.register(new Browser(mvc), wanted);
        confirm(browser, token).andExpect(status().isConflict());
        confirm(browser, token).andExpect(status().isBadRequest());
    }
}
