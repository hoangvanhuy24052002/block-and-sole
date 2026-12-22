package com.blockandsole.shared;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.auth.AuthTestSupport;
import com.blockandsole.shared.error.LogSafe;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/** Phase 16b security pass (spec section 20, D119). */
@IntegrationTest
class SecurityHardeningTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired StringRedisTemplate redis;

    @Test
    void apiAnswersCarryHeadersThatAllowNothingToLoadOrFrameThem() throws Exception {
        new Browser(mvc).perform(get("/api/v1/site"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"))
                .andExpect(header().string("Permissions-Policy", "camera=(), microphone=(), geolocation=()"));
        // Errors too, and nothing about the server.
        new Browser(mvc).perform(get("/api/v1/account/profile"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists("Content-Security-Policy"))
                .andExpect(header().doesNotExist("Server"))
                .andExpect(header().doesNotExist("X-Powered-By"));
    }

    @Test
    void signingInGivesANewSessionId() throws Exception {
        Browser browser = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.register(browser, email);
        // A session made before sign-in (a guest bag) must not survive into the signed-in one.
        browser.perform(get("/api/v1/cart")).andExpect(status().isOk());
        String before = browser.cookie("BSSESSION") == null ? null : browser.cookie("BSSESSION").getValue();
        AuthTestSupport.login(browser, email, AuthTestSupport.PASSWORD, false);
        String after = browser.cookie("BSSESSION").getValue();
        assertThat(after).isNotBlank().isNotEqualTo(before);
        assertThat(browser.cookie("BSSESSION").isHttpOnly()).isTrue();
    }

    @Test
    void sessionsAreKeptInRedisUnderOurPrefix() throws Exception {
        Browser browser = new Browser(mvc);
        String email = newEmail();
        long id = AuthTestSupport.signUp(browser, jdbc, email);
        // The per-person index is what lets a password change end the other sessions.
        assertThat(redis.keys("bs:session:sessions:*")).isNotEmpty();
        assertThat(redis.keys("bs:session:index:*PRINCIPAL_NAME*:" + id)).hasSize(1);
        assertThat(redis.keys("spring:session:*")).isEmpty();
    }

    @Test
    void errorTextIsMaskedBeforeItIsLogged() {
        assertThat(LogSafe.text("ERROR: duplicate key value violates unique constraint \"app_user_email_key\"\n"
                + "  Detail: Key (email)=(avery@example.com) already exists."))
                .contains("Key (email)=(…) already exists")
                .doesNotContain("avery@example.com");
        assertThat(LogSafe.text("550 5.1.1 <jordan.lee@mail.example.ca>: Recipient address rejected"))
                .isEqualTo("550 5.1.1 <<email>>: Recipient address rejected");
        assertThat(LogSafe.of(new IllegalStateException("x".repeat(500)))).hasSizeLessThan(330);
        assertThat(LogSafe.text(null)).isEmpty();
    }
}
