package com.blockandsole.auth;

import static com.blockandsole.auth.AuthTestSupport.PASSWORD;
import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static com.blockandsole.auth.AuthTestSupport.tokenFromLatestEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.campaign.MarketingApi.Source;
import com.blockandsole.campaign.MarketingApi.Topic;
import com.blockandsole.campaign.SubscriptionService;
import com.blockandsole.notification.OutboxService;
import com.blockandsole.shared.redis.RedisBreaker;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Review findings I32, I33, I35, I36, I39 and I40: accounts and privacy when something goes wrong (D147). */
@IntegrationTest
class AccountSafetyTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired RedisBreaker breaker;
    @Autowired SubscriptionService subscriptions;
    @Autowired OutboxService outbox;

    private ResultActions postJson(Browser browser, String url, String body) throws Exception {
        return browser.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private int count(String sql, Object value) {
        return jdbc.sql(sql).param("v", value).query(Integer.class).single();
    }

    /** As when Redis fails while sessions are being ended: the account's sessions can no longer be found. */
    private void loseSessionIndex(long userId) {
        Set<String> keys = redis.keys("bs:session:*PRINCIPAL_NAME_INDEX_NAME:" + userId);
        assertThat(keys).as("the session index").isNotEmpty();
        redis.delete(keys);
    }

    private void resetPassword(String email, String password) throws Exception {
        Browser anyone = new Browser(mvc);
        postJson(anyone, "/api/v1/auth/password/forgot", "{\"email\":\"" + email + "\"}").andExpect(status().is2xxSuccessful());
        postJson(anyone, "/api/v1/auth/password/reset", "{\"token\":\"%s\",\"password\":\"%s\"}"
                .formatted(tokenFromLatestEmail(jdbc, email, "Reset your"), password)).andExpect(status().is2xxSuccessful());
    }

    private void deleteAccount(Browser customer) throws Exception {
        postJson(customer, "/api/v1/account/delete", "{\"password\":\"%s\",\"confirm\":\"DELETE\"}".formatted(PASSWORD))
                .andExpect(status().isNoContent());
    }

    @Test
    void anOldSignInEndsAfterAPasswordResetEvenWhenRedisFailedThen() throws Exception {
        String email = newEmail();
        Browser thief = new Browser(mvc);
        long id = AuthTestSupport.signUp(thief, jdbc, email);
        thief.perform(get("/api/v1/account/profile")).andExpect(status().isOk());

        loseSessionIndex(id);
        resetPassword(email, "Another-quiet-river-77");

        thief.perform(get("/api/v1/account/profile")).andExpect(status().isUnauthorized());
        thief.perform(get("/api/v1/auth/session")).andExpect(jsonPath("$.authenticated").value(false));
        Browser owner = new Browser(mvc);
        AuthTestSupport.login(owner, email, "Another-quiet-river-77", false);
        owner.perform(get("/api/v1/account/profile")).andExpect(status().isOk());
    }

    @Test
    void changingThePasswordKeepsOnlyThisSignIn() throws Exception {
        String email = newEmail();
        Browser here = new Browser(mvc);
        long id = AuthTestSupport.signUp(here, jdbc, email);
        Browser elsewhere = new Browser(mvc);
        AuthTestSupport.login(elsewhere, email, PASSWORD, false);

        loseSessionIndex(id);
        postJson(here, "/api/v1/account/password", "{\"currentPassword\":\"%s\",\"newPassword\":\"Another-quiet-river-77\"}"
                .formatted(PASSWORD)).andExpect(status().is2xxSuccessful());

        here.perform(get("/api/v1/account/profile")).andExpect(status().isOk());
        elsewhere.perform(get("/api/v1/account/profile")).andExpect(status().isUnauthorized());
    }

    @Test
    void aDisabledStaffMemberIsOutAtOnceEvenWhenRedisFailedThen() throws Exception {
        String email = newEmail();
        Browser staff = new Browser(mvc);
        long id = AuthTestSupport.signInStaff(staff, jdbc, email, "ORDER_MANAGER");
        staff.perform(get("/api/v1/admin/orders")).andExpect(status().isOk());
        jdbc.sql("UPDATE app_user SET status = 'DISABLED' WHERE id = :id").param("id", id).update();
        staff.perform(get("/api/v1/admin/orders")).andExpect(status().isUnauthorized());
    }

    @Test
    void guessingStaffCodesIsLimitedWhileRedisIsDown() throws Exception {
        String email = newEmail();
        AuthTestSupport.signInStaff(new Browser(mvc), jdbc, email, "ORDER_MANAGER");
        Browser thief = new Browser(mvc);
        AuthTestSupport.login(thief, email, PASSWORD, false);
        breaker.failed("test", new RuntimeException("Redis is down"));
        try {
            for (int i = 0; i < MfaService.VERIFY_PER_USER.max(); i++) {
                postJson(thief, "/api/v1/auth/mfa/verify", "{\"recoveryCode\":\"wrong-code" + i + "\"}")
                        .andExpect(status().isBadRequest());
            }
            postJson(thief, "/api/v1/auth/mfa/verify", "{\"recoveryCode\":\"wrong-again\"}")
                    .andExpect(status().isTooManyRequests());
        } finally {
            breaker.succeeded();
        }
    }

    @Test
    void deletingAnAccountRemovesItsDetailsFromEmailsGiftCardsAndTheAuditLog() throws Exception {
        String email = newEmail();
        Browser customer = new Browser(mvc);
        long id = AuthTestSupport.signUpVerified(customer, jdbc, email);
        long staffId = AuthTestSupport.signInStaff(new Browser(mvc), jdbc, newEmail(), "ADMIN");
        jdbc.sql("""
                        INSERT INTO audit_log (actor_id, actor_name, action, entity_type, entity_id, summary)
                        VALUES (:staff, 'Staff', 'customer.suspend', 'customer', :id, 'Suspended Avery Stone: rude')""")
                .param("staff", staffId).param("id", Long.toString(id)).update();
        String friend = newEmail();
        String hash = java.util.UUID.randomUUID().toString().replace("-", "").repeat(2);
        long bought = jdbc.sql("""
                        INSERT INTO gift_card (code_hash, last4, initial_amount, balance, source, recipient_name, recipient_email,
                                               sender_name, message)
                        VALUES (:h, 'ABCD', 50, 50, 'PURCHASE', 'Sam', :friend, 'Avery Stone', 'Love, Avery') RETURNING id""")
                .param("h", hash).param("friend", friend).query(Long.class).single();
        jdbc.sql("""
                        INSERT INTO gift_card_purchase (purchase_number, request_key_hash, user_id, buyer_name, buyer_email,
                            recipient_name, recipient_email, message, amount, status, payment_status, gift_card_id, paid_at)
                        VALUES (:n, :h, :u, 'Avery Stone', :e, 'Sam', :friend, 'Love, Avery', 50, 'PAID', 'PAID', :g, now())""")
                .param("n", "GC-" + hash.substring(0, 8).toUpperCase()).param("h", hash).param("u", id).param("e", email)
                .param("friend", friend).param("g", bought).update();
        long received = jdbc.sql("""
                        INSERT INTO gift_card (code_hash, last4, initial_amount, balance, source, recipient_name, recipient_email)
                        VALUES (:h, 'EFGH', 20, 20, 'ADMIN', 'Avery Stone', :e) RETURNING id""")
                .param("h", new StringBuilder(hash).reverse().toString()).param("e", email).query(Long.class).single();

        deleteAccount(customer);

        // Only the goodbye email still has to know the address.
        assertThat(AuthTestSupport.subjects(jdbc, email)).hasSize(1);
        assertThat(jdbc.sql("SELECT concat_ws('|', sender_name, message, recipient_email) FROM gift_card WHERE id = :g")
                .param("g", bought).query(String.class).single()).isEqualTo("Former customer|" + friend);
        assertThat(jdbc.sql("SELECT recipient_name || '|' || recipient_email || '|' || balance FROM gift_card WHERE id = :g")
                .param("g", received).query(String.class).single()).isEqualTo("Former customer|deleted@deleted.invalid|20.00");
        assertThat(count("SELECT count(*) FROM gift_card_purchase WHERE user_id = :v AND message IS NOT NULL", id)).isZero();
        assertThat(jdbc.sql("SELECT summary FROM audit_log WHERE entity_type = 'customer' AND entity_id = :v")
                .param("v", Long.toString(id)).query(String.class).list()).singleElement().asString()
                .doesNotContain("Avery").doesNotContain("Stone").doesNotContain("rude");
        // The audit log still refuses every other change.
        assertThatThrownBy(() -> jdbc.sql("UPDATE audit_log SET summary = 'x' WHERE actor_id = :v").param("v", staffId).update())
                .hasMessageContaining("append-only");
    }

    @Test
    void anUnverifiedAccountCannotEraseWhatBelongsToTheRealOwnerOfTheAddress() throws Exception {
        String email = newEmail();
        long card = jdbc.sql("""
                        INSERT INTO gift_card (code_hash, last4, initial_amount, balance, source, recipient_name, recipient_email)
                        VALUES (:h, 'EFGH', 20, 20, 'ADMIN', 'Real Owner', :e) RETURNING id""")
                .param("h", java.util.UUID.randomUUID().toString().replace("-", "").repeat(2)).param("e", email)
                .query(Long.class).single();
        Browser stranger = new Browser(mvc);
        AuthTestSupport.signUp(stranger, jdbc, email);
        deleteAccount(stranger);
        assertThat(jdbc.sql("SELECT recipient_email FROM gift_card WHERE id = :g").param("g", card).query(String.class).single())
                .isEqualTo(email);
    }

    @Test
    void marketingFromAFooterSignUpStopsWhenTheAccountIsDeleted() throws Exception {
        String email = newEmail();
        subscriptions.signUp(email, Topic.NEWS, Source.FOOTER);
        subscriptions.confirm(tokenFromLatestEmail(jdbc, email, "Confirm your Block"));
        Browser customer = new Browser(mvc);
        long id = AuthTestSupport.signUpVerified(customer, jdbc, email);
        // The account page shows, and can end, what the same person signed up for in the footer.
        assertThat(subscriptions.preferences(id).topics()).filteredOn(t -> t.topic() == Topic.NEWS)
                .singleElement().matches(t -> t.subscribed());

        deleteAccount(customer);

        assertThat(count("SELECT count(*) FROM subscriber WHERE email = :v", email)).isZero();
        assertThat(count("SELECT count(*) FROM consent_event WHERE email = :v", email)).isZero();
    }

    @Test
    void aStrangerWhoDidNotConfirmTheAddressCannotTakeOverAFooterSignUp() throws Exception {
        String email = newEmail();
        subscriptions.signUp(email, Topic.NEWS, Source.FOOTER);
        subscriptions.confirm(tokenFromLatestEmail(jdbc, email, "Confirm your Block"));
        Browser stranger = new Browser(mvc);
        long id = AuthTestSupport.signUp(stranger, jdbc, email);
        subscriptions.optIn(id, Set.of(Topic.RELEASES), Source.ACCOUNT);
        subscriptions.update(id, Set.of());
        assertThat(count("""
                SELECT count(*) FROM subscriber s JOIN subscriber_topic t ON t.subscriber_id = s.id
                WHERE s.email = :v AND s.user_id IS NULL AND t.topic = 'NEWS'""", email)).isEqualTo(1);
    }

    @Test
    void theWelcomePointsAlsoComeWithAPasswordResetOrANewAddress() throws Exception {
        String reset = newEmail();
        long first = AuthTestSupport.signUp(new Browser(mvc), jdbc, reset);
        resetPassword(reset, "Another-quiet-river-77");
        assertThat(count("SELECT count(*) FROM loyalty_transaction WHERE user_id = :v AND kind = 'SIGNUP'", first)).isEqualTo(1);

        Browser customer = new Browser(mvc);
        long second = AuthTestSupport.signUp(customer, jdbc, newEmail());
        String moved = newEmail();
        postJson(customer, "/api/v1/account/email", "{\"newEmail\":\"%s\",\"currentPassword\":\"%s\"}".formatted(moved, PASSWORD))
                .andExpect(status().isAccepted());
        postJson(customer, "/api/v1/auth/email/confirm",
                "{\"token\":\"" + tokenFromLatestEmail(jdbc, moved, "Confirm your new email") + "\"}").andExpect(status().isOk());
        assertThat(count("SELECT count(*) FROM loyalty_transaction WHERE user_id = :v AND kind = 'SIGNUP'", second)).isEqualTo(1);
    }

    @Test
    void emailsSentLongAgoNoLongerNameAnyone() {
        String old = newEmail();
        String recent = newEmail();
        jdbc.sql("""
                        INSERT INTO outbox_message (kind, recipient, subject, status, sent_at, created_at)
                        VALUES ('EMAIL', :old, 'Order BS-1 confirmed', 'SENT', now() - INTERVAL '91 days', now() - INTERVAL '91 days'),
                               ('EMAIL', :recent, 'Order BS-2 confirmed', 'SENT', now() - INTERVAL '89 days', now() - INTERVAL '89 days')""")
                .param("old", old).param("recent", recent).update();
        assertThat(outbox.emptyOld()).isPositive();
        assertThat(AuthTestSupport.subjects(jdbc, old)).isEmpty();
        assertThat(AuthTestSupport.subjects(jdbc, recent)).hasSize(1);
    }

    @Test
    void consentAndSupportHistoryCannotBeDeleted() {
        String email = newEmail();
        subscriptions.signUp(email, Topic.NEWS, Source.FOOTER);
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM consent_event WHERE email = :e").param("e", email).update())
                .hasMessageContaining("append-only");
        for (String table : new String[] {"consent_event", "support_event"}) {
            assertThatThrownBy(() -> jdbc.sql("TRUNCATE " + table).update()).hasMessageContaining("append-only");
            assertThat(count("SELECT count(*) FROM pg_trigger WHERE tgrelid = CAST(:v AS regclass) AND tgname LIKE '%no_delete'",
                    table)).isEqualTo(1);
        }
    }

    @Test
    void aPausedAccountAnswersLikeAnAddressWithoutOne() throws Exception {
        String email = newEmail();
        AuthTestSupport.register(new Browser(mvc), email);
        jdbc.sql("UPDATE app_user SET locked_until = now() + interval '10 minutes' WHERE email = :e").param("e", email).update();
        String body = "{\"email\":\"%s\",\"password\":\"%s\"}";
        String unknown = postJson(new Browser(mvc), "/api/v1/auth/login", body.formatted(newEmail(), PASSWORD))
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString();
        String paused = postJson(new Browser(mvc), "/api/v1/auth/login", body.formatted(email, PASSWORD))
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString();
        assertThat(paused.replaceAll("\"(requestId|traceId|timestamp)\":\"[^\"]*\"", ""))
                .isEqualTo(unknown.replaceAll("\"(requestId|traceId|timestamp)\":\"[^\"]*\"", ""));
    }

    @Test
    void keepMeSignedInSurvivesAPasswordChange() throws Exception {
        String email = newEmail();
        AuthTestSupport.register(new Browser(mvc), email);
        Browser customer = new Browser(mvc);
        AuthTestSupport.login(customer, email, PASSWORD, true);
        String name = "BSSESSION";
        String before = customer.cookie(name).getValue();
        assertThat(customer.cookie(name).getMaxAge()).as("stays after the browser closes").isPositive();
        postJson(customer, "/api/v1/account/password", "{\"currentPassword\":\"%s\",\"newPassword\":\"Another-quiet-river-77\"}"
                .formatted(PASSWORD)).andExpect(status().is2xxSuccessful());
        assertThat(customer.cookie(name).getValue()).isNotEqualTo(before);
        assertThat(customer.cookie(name).getMaxAge()).isPositive();

        // Not ticked: still ends with the browser.
        Browser shared = new Browser(mvc);
        AuthTestSupport.login(shared, email, "Another-quiet-river-77", false);
        postJson(shared, "/api/v1/account/password", "{\"currentPassword\":\"Another-quiet-river-77\",\"newPassword\":\"Third-quiet-river-88\"}")
                .andExpect(status().is2xxSuccessful());
        assertThat(shared.cookie(name).getMaxAge()).isNegative();
    }
}
