package com.blockandsole.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Registers users and reads their emails from the outbox. */
public final class AuthTestSupport {

    public static final String PASSWORD = "Quiet-river-stone-42";
    private static final Pattern MFA_KEY = Pattern.compile("\"key\":\"([A-Z2-7]+)\"");
    private static final Pattern TOKEN = Pattern.compile("#token=([A-Za-z0-9_-]+)");

    private AuthTestSupport() {
    }

    public static String newEmail() {
        return "u" + UUID.randomUUID().toString().replace("-", "").substring(0, 12) + "@example.com";
    }

    public static void register(Browser browser, String email) throws Exception {
        browser.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                        {"email":"%s","password":"%s","firstName":"Avery","lastName":"Stone"}""".formatted(email, PASSWORD)))
                .andExpect(status().isAccepted());
    }

    public static void login(Browser browser, String email, String password, boolean rememberMe) throws Exception {
        browser.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
                        {"email":"%s","password":"%s","rememberMe":%s}""".formatted(email, password, rememberMe)))
                .andExpect(status().isOk());
    }

    /** Registers, then signs in. Returns the user id. */
    public static long signUp(Browser browser, JdbcClient jdbc, String email) throws Exception {
        register(browser, email);
        login(browser, email, PASSWORD, false);
        return userId(jdbc, email);
    }

    /** Registers, signs in and confirms the email (needed for reviews, D22). Returns the user id. */
    public static long signUpVerified(Browser browser, JdbcClient jdbc, String email) throws Exception {
        long id = signUp(browser, jdbc, email);
        String token = tokenFromLatestEmail(jdbc, email, "Confirm your email");
        browser.perform(post("/api/v1/auth/verify-email").contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\"}")).andExpect(status().isOk());
        return id;
    }

    /**
     * A staff account with only {@code role}, signed in with its password and with two-step sign-in set up,
     * so the session holds the role's staff permissions (D31). Returns the user id.
     */
    public static long signInStaff(Browser browser, JdbcClient jdbc, String email, String role) throws Exception {
        register(browser, email);
        long id = userId(jdbc, email);
        jdbc.sql("DELETE FROM user_role WHERE user_id = :id").param("id", id).update();
        jdbc.sql("INSERT INTO user_role (user_id, role_code) VALUES (:id, :role)").param("id", id).param("role", role).update();
        jdbc.sql("UPDATE app_user SET email_verified_at = now() WHERE id = :id").param("id", id).update();
        login(browser, email, PASSWORD, false);
        String setup = browser.perform(post("/api/v1/auth/mfa/setup").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        Matcher key = MFA_KEY.matcher(setup);
        assertThat(key.find()).as("set-up answer has a key").isTrue();
        String code = Totp.code(Totp.fromBase32(key.group(1)), Totp.step(java.time.Instant.now()));
        browser.perform(post("/api/v1/auth/mfa/setup/confirm").contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + code + "\"}")).andExpect(status().isOk());
        return id;
    }

    public static long userId(JdbcClient jdbc, String email) {
        return jdbc.sql("SELECT id FROM app_user WHERE email = :e").param("e", email).query(Long.class).single();
    }

    public static List<String> subjects(JdbcClient jdbc, String email) {
        return jdbc.sql("SELECT subject FROM outbox_message WHERE recipient = :e ORDER BY id")
                .param("e", email).query(String.class).list();
    }

    /** The token in the newest email to {@code email} whose subject contains {@code subjectPart}. */
    public static String tokenFromLatestEmail(JdbcClient jdbc, String email, String subjectPart) {
        String body = jdbc.sql("""
                        SELECT body_text FROM outbox_message
                        WHERE recipient = :e AND subject LIKE :s ORDER BY id DESC LIMIT 1""")
                .param("e", email).param("s", "%" + subjectPart + "%").query(String.class).single();
        Matcher m = TOKEN.matcher(body);
        assertThat(m.find()).as("email contains a token link").isTrue();
        return m.group(1);
    }
}
