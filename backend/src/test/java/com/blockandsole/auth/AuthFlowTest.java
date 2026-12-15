package com.blockandsole.auth;

import static com.blockandsole.auth.AuthTestSupport.PASSWORD;
import static com.blockandsole.auth.AuthTestSupport.login;
import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static com.blockandsole.auth.AuthTestSupport.register;
import static com.blockandsole.auth.AuthTestSupport.subjects;
import static com.blockandsole.auth.AuthTestSupport.tokenFromLatestEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@IntegrationTest
class AuthFlowTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    private ResultActions loginAttempt(Browser browser, String email, String password) throws Exception {
        return browser.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password)));
    }

    private ResultActions session(Browser browser) throws Exception {
        return browser.perform(get("/api/v1/auth/session"));
    }

    @Test
    void anonymousSessionIsNotAnError() throws Exception {
        session(new Browser(mvc))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticated").value(false))
                .andExpect(jsonPath("$.user").doesNotExist());
    }

    @Test
    void registrationQueuesAVerificationEmailAndUnverifiedCustomersCanSignIn() throws Exception {
        Browser browser = new Browser(mvc);
        String email = newEmail();
        register(browser, email.toUpperCase());

        assertThat(subjects(jdbc, email)).containsExactly("Confirm your email for Block & Sole");
        session(browser).andExpect(jsonPath("$.authenticated").value(false));

        login(browser, email, PASSWORD, false);
        session(browser)
                .andExpect(jsonPath("$.authenticated").value(true))
                .andExpect(jsonPath("$.user.email").value(email))
                .andExpect(jsonPath("$.user.firstName").value("Avery"))
                .andExpect(jsonPath("$.user.emailVerified").value(false))
                .andExpect(jsonPath("$.user.permissions", hasItem("account.manage")))
                .andExpect(jsonPath("$.user.permissions", not(hasItem("review.write"))));
    }

    @Test
    void registeringAnExistingEmailLooksTheSameButEmailsTheOwner() throws Exception {
        String email = newEmail();
        register(new Browser(mvc), email);
        register(new Browser(mvc), email);

        assertThat(subjects(jdbc, email)).containsExactly(
                "Confirm your email for Block & Sole", "You already have a Block & Sole account");
        assertThat(jdbc.sql("SELECT count(*) FROM app_user WHERE email = :e").param("e", email)
                .query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void weakPasswordsAreRefusedWithAFieldError() throws Exception {
        new Browser(mvc).perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                        {"email":"%s","password":"Password2026!","firstName":"A","lastName":"B"}""".formatted(newEmail())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("password"))
                .andExpect(jsonPath("$.errors[0].code").value("Common"));
    }

    @Test
    void wrongPasswordAndUnknownEmailGiveTheSameAnswer() throws Exception {
        Browser browser = new Browser(mvc);
        String email = newEmail();
        register(browser, email);

        String wrongPassword = loginAttempt(browser, email, "Not-the-password-99")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andReturn().getResponse().getContentAsString();
        String unknownEmail = loginAttempt(browser, newEmail(), "Not-the-password-99")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andReturn().getResponse().getContentAsString();

        assertThat(wrongPassword.replaceAll("\"requestId\":\"[^\"]*\"", ""))
                .isEqualTo(unknownEmail.replaceAll("\"requestId\":\"[^\"]*\"", ""));
    }

    @Test
    void tenWrongPasswordsPauseTheAccountAndEmailTheOwner() throws Exception {
        String email = newEmail();
        register(new Browser(mvc), email);

        for (int i = 0; i < 10; i++) {
            loginAttempt(new Browser(mvc), email, "Wrong-password-" + i).andExpect(status().isUnauthorized());
        }
        loginAttempt(new Browser(mvc), email, PASSWORD)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));

        assertThat(subjects(jdbc, email)).contains("Sign-in to your Block & Sole account was paused");
        assertThat(jdbc.sql("SELECT locked_until IS NOT NULL FROM app_user WHERE email = :e")
                .param("e", email).query(Boolean.class).single()).isTrue();
    }

    @Test
    void verificationLinkWorksOnceAndUnlocksVerifiedPermissions() throws Exception {
        Browser browser = new Browser(mvc);
        String email = newEmail();
        register(browser, email);
        login(browser, email, PASSWORD, false);
        String token = tokenFromLatestEmail(jdbc, email, "Confirm your email");

        browser.perform(post("/api/v1/auth/verify-email").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + token + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.emailVerified").value(true))
                .andExpect(jsonPath("$.user.permissions", hasItem("review.write")));
        session(browser).andExpect(jsonPath("$.user.permissions", hasItem("review.write")));

        new Browser(mvc).perform(post("/api/v1/auth/verify-email").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + token + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
    }

    @Test
    void resendingVerificationRetiresTheOldLink() throws Exception {
        Browser browser = new Browser(mvc);
        String email = newEmail();
        register(browser, email);
        login(browser, email, PASSWORD, false);
        String first = tokenFromLatestEmail(jdbc, email, "Confirm your email");

        browser.perform(post("/api/v1/auth/verify-email/resend")).andExpect(status().isAccepted());
        String second = tokenFromLatestEmail(jdbc, email, "Confirm your email");
        assertThat(second).isNotEqualTo(first);

        browser.perform(post("/api/v1/auth/verify-email").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + first + "\"}"))
                .andExpect(status().isBadRequest());
        browser.perform(post("/api/v1/auth/verify-email").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + second + "\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void forgotPasswordNeverRevealsWhetherAnAccountExists() throws Exception {
        String unknown = newEmail();
        new Browser(mvc).perform(post("/api/v1/auth/password/forgot").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + unknown + "\"}"))
                .andExpect(status().isAccepted());
        assertThat(subjects(jdbc, unknown)).isEmpty();
    }

    @Test
    void passwordResetChangesThePasswordOnceAndEndsEverySession() throws Exception {
        String email = newEmail();
        Browser laptop = new Browser(mvc);
        register(laptop, email);
        login(laptop, email, PASSWORD, false);

        Browser phone = new Browser(mvc);
        phone.perform(post("/api/v1/auth/password/forgot").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isAccepted());
        String token = tokenFromLatestEmail(jdbc, email, "Reset your");
        String newPassword = "Brand-new-laces-7731";

        phone.perform(post("/api/v1/auth/password/reset").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"%s\",\"password\":\"%s\"}".formatted(token, newPassword)))
                .andExpect(status().isNoContent());

        session(laptop).andExpect(jsonPath("$.authenticated").value(false));
        loginAttempt(phone, email, PASSWORD).andExpect(status().isUnauthorized());
        login(phone, email, newPassword, false);
        session(phone).andExpect(jsonPath("$.user.emailVerified").value(true));
        assertThat(subjects(jdbc, email)).contains("Your Block & Sole password was changed");

        new Browser(mvc).perform(post("/api/v1/auth/password/reset").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"%s\",\"password\":\"%s\"}".formatted(token, "Another-new-pass-123")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
    }

    @Test
    void signInStartsANewSessionIdAndRememberMeMakesTheCookiePersistent() throws Exception {
        String email = newEmail();
        Browser browser = new Browser(mvc);
        register(browser, email);

        login(browser, email, PASSWORD, false);
        Cookie first = browser.cookie("BSSESSION");
        assertThat(first).isNotNull();
        assertThat(first.getMaxAge()).isEqualTo(-1);
        assertThat(first.isHttpOnly()).isTrue();

        login(browser, email, PASSWORD, true);
        Cookie second = browser.cookie("BSSESSION");
        assertThat(second.getValue()).isNotEqualTo(first.getValue());
        assertThat(second.getMaxAge()).isPositive();
    }

    @Test
    void logoutEndsTheSession() throws Exception {
        Browser browser = new Browser(mvc);
        String email = newEmail();
        register(browser, email);
        login(browser, email, PASSWORD, false);

        browser.perform(post("/api/v1/auth/logout")).andExpect(status().isNoContent());
        session(browser).andExpect(jsonPath("$.authenticated").value(false));
        browser.perform(get("/api/v1/account/profile")).andExpect(status().isUnauthorized());
    }

    @Test
    void changingThePasswordKeepsThisSessionAndEndsOthers() throws Exception {
        String email = newEmail();
        Browser here = new Browser(mvc);
        register(here, email);
        login(here, email, PASSWORD, false);
        Browser elsewhere = new Browser(mvc);
        login(elsewhere, email, PASSWORD, false);

        here.perform(post("/api/v1/account/password").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"wrong-one-entirely\",\"newPassword\":\"Fresh-court-shoes-88\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("currentPassword"));

        here.perform(post("/api/v1/account/password").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"%s\",\"newPassword\":\"Fresh-court-shoes-88\"}".formatted(PASSWORD)))
                .andExpect(status().isNoContent());

        session(here).andExpect(jsonPath("$.authenticated").value(true));
        session(elsewhere).andExpect(jsonPath("$.authenticated").value(false));
    }

    @Test
    void stateChangingCallsNeedACsrfToken() throws Exception {
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"a@b.co\",\"password\":\"x\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
    }
}
