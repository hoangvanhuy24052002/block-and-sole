package com.blockandsole.notification;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.auth.AuthTestSupport;
import com.blockandsole.notification.InAppNotificationService.Topic;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

/** In-app notifications and preferences (Phase 14, D99, D100). */
@IntegrationTest
@org.springframework.context.annotation.Import(com.blockandsole.catalog.CatalogueFixtures.class)
class NotificationTest {

    @Autowired com.blockandsole.catalog.CatalogueFixtures fx;

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    @Autowired InAppNotificationService notifications;
    @Autowired TransactionTemplate tx;

    private void notify(long userId, Topic topic, String title) {
        tx.executeWithoutResult(s -> notifications.notify(userId, topic, title, "Body of " + title, "/account/orders/BS-TEST0000"));
    }

    @Test
    void customersReadTheirOwnNotificationsOnly() throws Exception {
        Browser alice = new Browser(mvc);
        long aliceId = AuthTestSupport.signUp(alice, jdbc, newEmail());
        Browser bob = new Browser(mvc);
        AuthTestSupport.signUp(bob, jdbc, newEmail());
        notify(aliceId, Topic.ORDER, "Order shipped");
        notify(aliceId, Topic.DRAW, "Draw result");

        JsonNode list = json.readTree(alice.perform(get("/api/v1/account/notifications")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(list.get("unread").asLong()).isEqualTo(2);
        assertThat(list.get("items").get(0).get("title").asText()).isEqualTo("Draw result");
        long id = list.get("items").get(0).get("id").asLong();

        bob.perform(post("/api/v1/account/notifications/" + id + "/read")).andExpect(status().isNotFound());
        assertThat(json.readTree(bob.perform(get("/api/v1/account/notifications")).andReturn().getResponse()
                .getContentAsString()).get("total").asLong()).isZero();

        alice.perform(post("/api/v1/account/notifications/" + id + "/read"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.unread").value(1));
        alice.perform(post("/api/v1/account/notifications/read-all")).andExpect(status().isOk());
        alice.perform(get("/api/v1/account/notifications/unread")).andExpect(jsonPath("$.unread").value(0));
        new Browser(mvc).perform(get("/api/v1/account/notifications")).andExpect(status().isUnauthorized());
    }

    @Test
    void preferencesTurnInAppAndOptionalEmailsOff() throws Exception {
        Browser alice = new Browser(mvc);
        long aliceId = AuthTestSupport.signUp(alice, jdbc, newEmail());
        alice.perform(get("/api/v1/account/notification-preferences"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.topic == 'RELEASE')].emailOptional").value(true))
                .andExpect(jsonPath("$[?(@.topic == 'ORDER')].emailOptional").value(false));

        alice.perform(put("/api/v1/account/notification-preferences").contentType(MediaType.APPLICATION_JSON).content("""
                        {"topics":[{"topic":"ORDER","inApp":false,"email":false},{"topic":"RELEASE","inApp":true,"email":false}]}"""))
                .andExpect(status().isOk())
                // Order emails can't be turned off whatever is sent.
                .andExpect(jsonPath("$[?(@.topic == 'ORDER')].email").value(true))
                .andExpect(jsonPath("$[?(@.topic == 'ORDER')].inApp").value(false))
                .andExpect(jsonPath("$[?(@.topic == 'RELEASE')].email").value(false));

        assertThat(notifications.emailAllowed(aliceId, Topic.RELEASE)).isFalse();
        assertThat(notifications.emailAllowed(aliceId, Topic.ORDER)).isTrue();
        notify(aliceId, Topic.ORDER, "Hidden");
        notify(aliceId, Topic.RELEASE, "Shown");
        assertThat(jdbc.sql("SELECT title FROM notification WHERE user_id = :u").param("u", aliceId).query(String.class).list())
                .containsExactly("Shown");

        alice.perform(put("/api/v1/account/notification-preferences").contentType(MediaType.APPLICATION_JSON).content("""
                        {"topics":[{"topic":"NEWSLETTER","inApp":true,"email":true}]}""")).andExpect(status().isBadRequest());
    }

    @Test
    void aPaidOrderAppearsInTheAccountsNotifications() throws Exception {
        String email = newEmail();
        Browser alice = new Browser(mvc);
        AuthTestSupport.signUp(alice, jdbc, email);
        var shoe = com.blockandsole.order.OrderTestSupport.shoe(fx, jdbc, "99.00", 3);
        String number = com.blockandsole.order.OrderTestSupport.buy(mvc, alice, json, shoe.sku(), email);
        alice.perform(get("/api/v1/account/notifications"))
                .andExpect(jsonPath("$.items[0].title").value("Order " + number + " confirmed"))
                .andExpect(jsonPath("$.items[0].link").value("/account/orders/" + number));
    }

    @Test
    void notificationsAreKeptNinetyDays() {
        long userId = jdbc.sql("SELECT id FROM app_user ORDER BY id LIMIT 1").query(Long.class).single();
        jdbc.sql("""
                INSERT INTO notification (user_id, topic, title, body, created_at)
                VALUES (:u, 'ORDER', 'Old', 'Old', now() - interval '91 days'), (:u, 'ORDER', 'Recent', 'Recent', now() - interval '89 days')
                """).param("u", userId).update();
        notifications.purge();
        assertThat(jdbc.sql("SELECT title FROM notification WHERE user_id = :u AND title IN ('Old', 'Recent')")
                .param("u", userId).query(String.class).list()).containsExactly("Recent");
    }
}
