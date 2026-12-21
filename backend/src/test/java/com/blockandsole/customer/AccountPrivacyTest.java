package com.blockandsole.customer;

import static com.blockandsole.auth.AuthTestSupport.PASSWORD;
import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.auth.AuthTestSupport;
import com.blockandsole.catalog.CatalogueFixtures;
import com.blockandsole.order.OrderTestSupport;
import com.blockandsole.order.OrderTestSupport.Shoe;
import com.blockandsole.payment.FakePaymentProvider;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/** Phase 16a: the language choice, download my data (D114) and delete my account (D113). */
@IntegrationTest
@Import(CatalogueFixtures.class)
class AccountPrivacyTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    @Autowired CatalogueFixtures fx;
    @Autowired FakePaymentProvider provider;
    @Autowired org.springframework.cache.CacheManager caches;

    @BeforeEach
    void setUp() {
        provider.reset();
    }

    private static String deleteBody(String password, String confirm) {
        return "{\"password\":\"%s\",\"confirm\":\"%s\"}".formatted(password, confirm);
    }

    private String one(String sql, Object id) {
        return jdbc.sql(sql).param("id", id).query(String.class).single();
    }

    @Test
    void theLanguageChoiceIsSavedAndEmailsFollowIt() throws Exception {
        Browser customer = new Browser(mvc);
        String email = newEmail();
        long id = AuthTestSupport.signUp(customer, jdbc, email);

        customer.perform(put("/api/v1/account/language").contentType(MediaType.APPLICATION_JSON).content("{\"locale\":\"fr\"}"))
                .andExpect(status().isNoContent());
        assertThat(one("SELECT locale FROM app_user WHERE id = :id", id)).isEqualTo("fr");
        customer.perform(put("/api/v1/account/language").contentType(MediaType.APPLICATION_JSON).content("{\"locale\":\"de\"}"))
                .andExpect(status().isBadRequest());

        // A French customer's email is written in French.
        customer.perform(post("/api/v1/auth/verify-email/resend").contentType(MediaType.APPLICATION_JSON).content("{}"));
        assertThat(AuthTestSupport.subjects(jdbc, email)).last().asString().doesNotContain("Confirm your email");
    }

    @Test
    void theDataDownloadAsksForThePasswordAndHoldsOnlyThisAccount() throws Exception {
        Browser customer = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.signUp(customer, jdbc, email);
        Browser other = new Browser(mvc);
        String otherEmail = newEmail();
        AuthTestSupport.signUp(other, jdbc, otherEmail);
        other.perform(post("/api/v1/account/addresses").contentType(MediaType.APPLICATION_JSON)
                .content(AccountControllerTest.address("M5H 2N2", true))).andExpect(status().isCreated());

        customer.perform(post("/api/v1/account/data-export").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"not-my-password\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("password"))
                .andExpect(jsonPath("$.errors[0].code").value("Incorrect"));

        String body = customer.perform(post("/api/v1/account/data-export").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"%s\"}".formatted(PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment;")))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(body);
        assertThat(data.at("/account/email").asText()).isEqualTo(email);
        assertThat(data.get("addresses")).isEmpty();
        assertThat(body).doesNotContain(otherEmail).doesNotContain("password_hash").doesNotContain("$2a$");

        // Three downloads an hour.
        for (int i = 0; i < 2; i++) {
            customer.perform(post("/api/v1/account/data-export").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"password\":\"%s\"}".formatted(PASSWORD))).andExpect(status().isOk());
        }
        customer.perform(post("/api/v1/account/data-export").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"%s\"}".formatted(PASSWORD)))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void anOrderInProgressBlocksDeletionThenTheAccountIsEmptiedAndTheOrderKeptWithoutTheName() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "80.00", 5);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        long id = AuthTestSupport.signUpVerified(customer, jdbc, email);
        String number = OrderTestSupport.buy(mvc, customer, json, shoe.sku(), email);
        // Marketing consent: its history must outlive the account, without the address (D108, D113).
        customer.perform(put("/api/v1/account/marketing").contentType(MediaType.APPLICATION_JSON)
                .content("{\"topics\":[\"NEWS\"]}")).andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT count(*) FROM consent_event WHERE email = :e").param("e", email).query(Integer.class).single())
                .isPositive();
        customer.perform(post("/api/v1/account/addresses").contentType(MediaType.APPLICATION_JSON)
                .content(AccountControllerTest.address("M5H 2N2", true))).andExpect(status().isCreated());
        Browser other = new Browser(mvc);
        String otherEmail = newEmail();
        long otherId = AuthTestSupport.signUp(other, jdbc, otherEmail);
        other.perform(post("/api/v1/account/addresses").contentType(MediaType.APPLICATION_JSON)
                .content(AccountControllerTest.address("V6B 1A1", true))).andExpect(status().isCreated());

        customer.perform(get("/api/v1/account/deletion"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(false))
                .andExpect(jsonPath("$.orders", hasSize(1)))
                .andExpect(jsonPath("$.orders[0]").value(number));
        customer.perform(post("/api/v1/account/delete").contentType(MediaType.APPLICATION_JSON).content(deleteBody(PASSWORD, "DELETE")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DELETE_BLOCKED"));

        jdbc.sql("UPDATE customer_order SET status = 'DELIVERED' WHERE order_number = :n").param("n", number).update();
        customer.perform(get("/api/v1/account/deletion")).andExpect(jsonPath("$.allowed").value(true));

        // The word and the password are both checked.
        customer.perform(post("/api/v1/account/delete").contentType(MediaType.APPLICATION_JSON).content(deleteBody(PASSWORD, "delete please")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("confirm"));
        customer.perform(post("/api/v1/account/delete").contentType(MediaType.APPLICATION_JSON).content(deleteBody("wrong-password-1", "DELETE")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("password"));

        customer.perform(post("/api/v1/account/delete").contentType(MediaType.APPLICATION_JSON).content(deleteBody(PASSWORD, "DELETE")))
                .andExpect(status().isNoContent());

        // Signed out here, and the old password no longer works.
        customer.perform(get("/api/v1/account/profile")).andExpect(status().isUnauthorized());
        Browser again = new Browser(mvc);
        again.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, PASSWORD)))
                .andExpect(status().isUnauthorized());

        assertThat(one("SELECT status FROM app_user WHERE id = :id", id)).isEqualTo("DELETED");
        assertThat(one("SELECT email FROM app_user WHERE id = :id", id)).endsWith("@deleted.invalid");
        assertThat(jdbc.sql("SELECT count(*) FROM user_address WHERE user_id = :id").param("id", id).query(Integer.class).single())
                .isZero();
        assertThat(one("SELECT email || ' ' || first_name || ' ' || coalesce(phone, '-') FROM customer_order WHERE order_number = :id",
                number)).isEqualTo("deleted@deleted.invalid Former -");
        assertThat(one("SELECT ship_line1 FROM customer_order WHERE order_number = :id", number)).isEqualTo("Removed");
        assertThat(one("SELECT action FROM audit_log WHERE actor_id = :id ORDER BY id DESC LIMIT 1", id))
                .isEqualTo("account.delete");
        assertThat(AuthTestSupport.subjects(jdbc, email)).isNotEmpty();

        assertThat(jdbc.sql("SELECT count(*) FROM consent_event WHERE email = :e").param("e", email).query(Integer.class).single())
                .isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM consent_event WHERE email LIKE 'sha256:%' AND subscriber_id IS NULL")
                .query(Integer.class).single()).isPositive();
        assertThat(jdbc.sql("SELECT count(*) FROM subscriber WHERE user_id = :id").param("id", id).query(Integer.class).single())
                .isZero();
        // Still append-only for anything else.
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.sql(
                        "UPDATE consent_event SET source = 'ADMIN' WHERE email LIKE 'sha256:%'").update())
                .hasMessageContaining("append-only");

        // Nobody else is touched.
        assertThat(one("SELECT status FROM app_user WHERE id = :id", otherId)).isEqualTo("ACTIVE");
        assertThat(jdbc.sql("SELECT count(*) FROM user_address WHERE user_id = :id").param("id", otherId).query(Integer.class).single())
                .isEqualTo(1);
    }

    @Test
    void staffCannotDeleteThemselves() throws Exception {
        Browser staff = new Browser(mvc);
        AuthTestSupport.signInStaff(staff, jdbc, newEmail(), "ORDER_MANAGER");
        staff.perform(get("/api/v1/account/deletion"))
                .andExpect(jsonPath("$.allowed").value(false))
                .andExpect(jsonPath("$.staff").value(true));
        staff.perform(post("/api/v1/account/delete").contentType(MediaType.APPLICATION_JSON).content(deleteBody(PASSWORD, "DELETE")))
                .andExpect(status().isForbidden());
    }

    @Test
    void frenchPagesFallBackToEnglishAndSayWhichIsWhich() throws Exception {
        Browser visitor = new Browser(mvc);
        // A French question with no translation yet: it shows in English and says so. Put back afterwards.
        long faqId = jdbc.sql("SELECT min(id) FROM faq_entry").query(Long.class).single();
        java.util.Map<String, Object> saved = jdbc.sql("SELECT question_fr, answer_fr FROM faq_entry WHERE id = :id")
                .param("id", faqId).query().singleRow();
        jdbc.sql("UPDATE faq_entry SET question_fr = NULL, answer_fr = NULL WHERE id = :id").param("id", faqId).update();
        caches.getCache(com.blockandsole.shared.config.CacheNames.FAQ).clear();
        String body = visitor.perform(get("/api/v1/content/faq").header("Accept-Language", "fr-CA"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(body).contains("\"lang\":\"en\"");
        String english = visitor.perform(get("/api/v1/content/faq"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(english).doesNotContain("\"lang\":\"en\"");
        jdbc.sql("UPDATE faq_entry SET question_fr = :q, answer_fr = :a WHERE id = :id")
                .param("q", saved.get("question_fr")).param("a", saved.get("answer_fr")).param("id", faqId).update();
        caches.getCache(com.blockandsole.shared.config.CacheNames.FAQ).clear();
    }
}
