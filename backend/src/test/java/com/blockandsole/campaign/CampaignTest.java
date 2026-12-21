package com.blockandsole.campaign;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.auth.AuthTestSupport;
import com.blockandsole.campaign.MarketingApi.Topic;
import com.blockandsole.catalog.CatalogueFixtures;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.Color;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Marketing consent, campaigns, click results and the price-drop digest (Phase 15, D101–D107). */
@IntegrationTest
class CampaignTest {

    private static final Pattern TOKEN = Pattern.compile("#token=([A-Za-z0-9_-]+)");
    private static final Pattern CLICK = Pattern.compile("/api/v1/email/c/([A-Za-z0-9_-]+)/(\\d+)");

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    @Autowired CatalogueFixtures fx;
    @Autowired SubscriptionService subscriptions;
    @Autowired CampaignSender sender;

    private String savedAddress;
    private long colourway;

    @BeforeEach
    void setUp() {
        savedAddress = jdbc.sql("SELECT value FROM setting WHERE setting_key = 'store.address'").query(String.class).single();
        String slug = CatalogueFixtures.unique("brand");
        long brand = fx.brand(slug, "Brand " + slug);
        fx.category("men", "Men");
        long category = fx.category("men/" + CatalogueFixtures.unique("cat"), "Mail running");
        long product = fx.product(CatalogueFixtures.unique("mail"), "Mail Runner", brand, "MEN", category, "x");
        colourway = fx.colourway(product, "Cloud", "white", "140.00", null, 0);
        fx.sizes(colourway, 2, 2, 2);
        fx.primaryImage(colourway, Color.WHITE);
        fx.publish(product);
    }

    @AfterEach
    void restore() {
        jdbc.sql("UPDATE setting SET value = :v WHERE setting_key = 'store.address'").param("v", savedAddress).update();
    }

    private JsonNode read(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private static String body(String json, Object... args) {
        return json.formatted(args);
    }

    private ResultActions postJson(Browser b, String url, String content) throws Exception {
        return b.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(content));
    }

    private Browser admin() throws Exception {
        Browser b = new Browser(mvc);
        AuthTestSupport.signInStaff(b, jdbc, newEmail(), "ADMIN");
        return b;
    }

    /** A verified customer opted in to {@code topics}, with a default address in {@code province}. */
    private Browser subscriber(String email, String province, String topics) throws Exception {
        Browser b = new Browser(mvc);
        long id = AuthTestSupport.signUpVerified(b, jdbc, email);
        b.perform(put("/api/v1/account/marketing").contentType(MediaType.APPLICATION_JSON)
                .content("{\"topics\":[" + topics + "]}")).andExpect(status().isOk());
        jdbc.sql("""
                        INSERT INTO user_address (user_id, first_name, last_name, line1, city, province, postal_code, is_default)
                        VALUES (:u, 'Avery', 'Stone', '1 Test St', 'Iqaluit', :p, 'X0A 0H0', TRUE)
                        """)
                .param("u", id).param("p", province).update();
        return b;
    }

    private String campaign(String audience) {
        return body("""
                {"name":"Spring drop","topic":"NEWS","subject":"New season, new pairs","preheader":"Fresh for spring",
                 "blocks":[{"type":"HEADING","text":"Spring is here"},
                           {"type":"TEXT","text":"Light runners for long days.\\n\\nSee what's new."},
                           {"type":"BUTTON","label":"Shop the sale","path":"/sale"},
                           {"type":"PRODUCTS","colourwayIds":[%d]}],
                 "audience":%s}""", colourway, audience);
    }

    @Test
    void aFooterSignUpWaitsForTheEmailedLink() throws Exception {
        String email = newEmail();
        Browser guest = new Browser(mvc);
        postJson(guest, "/api/v1/email/subscribe", "{\"email\":\"" + email.toUpperCase() + "\"}").andExpect(status().isAccepted());
        long id = jdbc.sql("SELECT id FROM subscriber WHERE email = :e").param("e", email).query(Long.class).single();
        assertThat(subscriptions.canSend(id, Topic.NEWS)).as("not before confirming").isFalse();
        // Same answer again; nothing reveals whether the address was known.
        postJson(guest, "/api/v1/email/subscribe", "{\"email\":\"" + email + "\"}").andExpect(status().isAccepted());

        String token = AuthTestSupport.tokenFromLatestEmail(jdbc, email, "Confirm your Block & Sole emails");
        postJson(guest, "/api/v1/email/confirm", "{\"token\":\"" + token + "\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.topics[0]").value("NEWS"));
        assertThat(subscriptions.canSend(id, Topic.NEWS)).isTrue();
        postJson(guest, "/api/v1/email/confirm", "{\"token\":\"" + token + "\"}").andExpect(status().isBadRequest());
        assertThat(jdbc.sql("SELECT action || ':' || source FROM consent_event WHERE subscriber_id = :s ORDER BY id")
                .param("s", id).query(String.class).list()).containsExactly("GRANTED:FOOTER", "CONFIRMED:EMAIL_LINK");
        // The consent record is append-only.
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.sql("UPDATE consent_event SET source = 'ADMIN' WHERE subscriber_id = :s")
                .param("s", id).update()).hasMessageContaining("append-only");
    }

    @Test
    void theRegistrationBoxCountsOnceTheEmailIsVerified() throws Exception {
        String email = newEmail();
        Browser b = new Browser(mvc);
        b.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                        {"email":"%s","password":"%s","firstName":"Avery","lastName":"Stone","marketingOptIn":true}"""
                        .formatted(email, AuthTestSupport.PASSWORD)))
                .andExpect(status().isAccepted());
        long user = AuthTestSupport.userId(jdbc, email);
        long id = jdbc.sql("SELECT id FROM subscriber WHERE user_id = :u").param("u", user).query(Long.class).single();
        assertThat(jdbc.sql("SELECT source FROM subscriber_topic WHERE subscriber_id = :s AND topic = 'NEWS'")
                .param("s", id).query(String.class).single()).isEqualTo("REGISTRATION");
        assertThat(subscriptions.canSend(id, Topic.NEWS)).as("email not verified yet").isFalse();
        jdbc.sql("UPDATE app_user SET email_verified_at = now() WHERE id = :u").param("u", user).update();
        assertThat(subscriptions.canSend(id, Topic.NEWS)).isTrue();

        // Without the box, nothing is recorded.
        String other = newEmail();
        AuthTestSupport.register(new Browser(mvc), other);
        assertThat(jdbc.sql("SELECT count(*) FROM subscriber WHERE user_id = :u")
                .param("u", AuthTestSupport.userId(jdbc, other)).query(Long.class).single()).isZero();
    }

    @Test
    void customersChooseTopicsAndLeaveFromTheLink() throws Exception {
        String email = newEmail();
        Browser b = subscriber(email, "ON", "\"NEWS\",\"PRICE_DROPS\"");
        read(b.perform(get("/api/v1/account/marketing")).andExpect(status().isOk()));
        b.perform(get("/api/v1/account/marketing")).andExpect(jsonPath("$.emailVerified").value(true))
                .andExpect(jsonPath("$.topics[0].topic").value("NEWS")).andExpect(jsonPath("$.topics[0].subscribed").value(true))
                .andExpect(jsonPath("$.topics[1].subscribed").value(false))
                .andExpect(jsonPath("$.topics[2].subscribed").value(true));
        long id = jdbc.sql("SELECT id FROM subscriber WHERE user_id = :u").param("u", AuthTestSupport.userId(jdbc, email))
                .query(Long.class).single();
        String key = subscriptions.unsubscribeKey(id);

        Browser anyone = new Browser(mvc);
        postJson(anyone, "/api/v1/email/unsubscribe/lookup", "{\"token\":\"" + key + "\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email.charAt(0) + "•••@example.com"))
                .andExpect(jsonPath("$.topics.length()").value(2));
        postJson(anyone, "/api/v1/email/unsubscribe", "{\"key\":\"" + key + "\",\"topic\":\"PRICE_DROPS\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.topics.length()").value(1));
        postJson(anyone, "/api/v1/email/unsubscribe", "{\"key\":\"" + key + "\",\"all\":true}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.topics.length()").value(0));
        postJson(anyone, "/api/v1/email/unsubscribe/lookup", "{\"token\":\"nope\"}").andExpect(status().isNotFound());
        assertThat(jdbc.sql("SELECT count(*) FROM consent_event WHERE subscriber_id = :s AND action = 'WITHDRAWN'")
                .param("s", id).query(Long.class).single()).isEqualTo(2);
        new Browser(mvc).perform(get("/api/v1/account/marketing")).andExpect(status().isUnauthorized());
    }

    @Test
    void aCampaignGoesOnlyToThoseWhoStillWantItAndCountsClicks() throws Exception {
        String keep = newEmail();
        String leave = newEmail();
        subscriber(keep, "NU", "\"NEWS\"");
        Browser leaver = subscriber(leave, "NU", "\"NEWS\"");
        Browser admin = admin();
        String nunavut = "{\"provinces\":[\"NU\"],\"levels\":[],\"neverBought\":false,\"brandIds\":[]}";

        postJson(admin, "/api/v1/admin/campaigns/audience", "{\"topic\":\"NEWS\",\"audience\":" + nunavut + "}")
                .andExpect(jsonPath("$.people").value(2));
        postJson(admin, "/api/v1/admin/campaigns/audience",
                "{\"topic\":\"NEWS\",\"audience\":{\"provinces\":[\"NU\"],\"levels\":[\"STARTER\"],\"neverBought\":true}}")
                .andExpect(jsonPath("$.people").value(2));
        postJson(admin, "/api/v1/admin/campaigns/audience",
                "{\"topic\":\"NEWS\",\"audience\":{\"provinces\":[\"NU\"],\"boughtWithinDays\":30}}")
                .andExpect(jsonPath("$.people").value(0));

        // Links must be pages of this store.
        postJson(admin, "/api/v1/admin/campaigns", campaign(nunavut).replace("\"/sale\"", "\"//evil.example\""))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("blocks[2].path"));
        JsonNode created = read(postJson(admin, "/api/v1/admin/campaigns", campaign(nunavut)).andExpect(status().isCreated()));
        long id = created.get("id").asLong();
        assertThat(created.get("status").asText()).isEqualTo("DRAFT");

        JsonNode preview = read(postJson(admin, "/api/v1/admin/campaigns/preview", campaign(nunavut)).andExpect(status().isOk()));
        assertThat(preview.get("html").asText()).contains("Spring is here", "Mail Runner", "$140.00", "Unsubscribe");
        assertThat(read(admin.perform(post("/api/v1/admin/campaigns/" + id + "/test")).andExpect(status().isOk()))
                .get("to").asText()).contains("•••@example.com");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_message WHERE subject = '[Test] New season, new pairs'")
                .query(Long.class).single()).isPositive();

        // No mailing address in Settings: sending is refused (every marketing email must show it).
        jdbc.sql("UPDATE setting SET value = '' WHERE setting_key = 'store.address'").update();
        postJson(admin, "/api/v1/admin/campaigns/" + id + "/schedule", "{\"version\":0}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("sender"));
        jdbc.sql("UPDATE setting SET value = '100 Queen St W, Toronto, ON M5H 2N2' WHERE setting_key = 'store.address'").update();
        postJson(admin, "/api/v1/admin/campaigns/" + id + "/schedule", "{\"version\":0}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SENDING"))
                .andExpect(jsonPath("$.results.recipients").value(2));
        admin.perform(put("/api/v1/admin/campaigns/" + id).contentType(MediaType.APPLICATION_JSON)
                .content(campaign(nunavut).replaceFirst("\"audience\"", "\"version\":1,\"audience\"")))
                .andExpect(status().isConflict());

        // Someone leaves before their turn: consent is checked again just before queuing.
        leaver.perform(put("/api/v1/account/marketing").contentType(MediaType.APPLICATION_JSON).content("{\"topics\":[]}"))
                .andExpect(status().isOk());
        sender.sendBatch(1000);
        admin.perform(get("/api/v1/admin/campaigns/" + id)).andExpect(jsonPath("$.status").value("SENT"))
                .andExpect(jsonPath("$.results.queued").value(1)).andExpect(jsonPath("$.results.skipped").value(1));
        assertThat(AuthTestSupport.subjects(jdbc, leave)).doesNotContain("New season, new pairs");

        record Mail(String html, String text, String unsubscribe, int priority) {
        }
        Mail mail = jdbc.sql("""
                        SELECT body_html, body_text, list_unsubscribe, priority FROM outbox_message
                        WHERE recipient = :e AND subject = 'New season, new pairs'""")
                .param("e", keep).query((rs, n) -> new Mail(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4)))
                .single();
        assertThat(mail.priority()).as("waits behind service email").isEqualTo(1);
        assertThat(mail.text()).contains("100 Queen St W, Toronto, ON M5H 2N2", "Unsubscribe: http://localhost:5173/unsubscribe#key=");
        assertThat(mail.html()).doesNotContain("RCPTKEYPLACEHOLDER");
        assertThat(mail.unsubscribe()).startsWith("http://localhost:5173/api/v1/email/one-click?key=");

        // A click is counted and goes to the saved page only.
        Matcher click = CLICK.matcher(mail.html());
        assertThat(click.find()).isTrue();
        new Browser(mvc).perform(get("/api/v1/email/c/" + click.group(1) + "/" + click.group(2)))
                .andExpect(status().isFound()).andExpect(header().string("Location", "http://localhost:5173/sale"));
        new Browser(mvc).perform(get("/api/v1/email/c/" + click.group(1) + "/999999999"))
                .andExpect(status().isFound()).andExpect(header().string("Location", "http://localhost:5173/"));

        // One-click unsubscribe from a mail app: no CSRF token, the key is the proof.
        String key = mail.unsubscribe().substring(mail.unsubscribe().indexOf("key=") + 4);
        mvc.perform(post("/api/v1/email/one-click").param("key", key).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .content("List-Unsubscribe=One-Click")).andExpect(status().isOk());
        admin.perform(get("/api/v1/admin/campaigns/" + id)).andExpect(jsonPath("$.results.sent").value(0))
                .andExpect(jsonPath("$.results.clickers").value(1)).andExpect(jsonPath("$.results.clicks").value(1))
                .andExpect(jsonPath("$.results.unsubscribed").value(1))
                .andExpect(jsonPath("$.links[0].path").value("/sale")).andExpect(jsonPath("$.links[0].clicks").value(1));
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE action = 'campaign.send' AND entity_id = :id")
                .param("id", String.valueOf(id)).query(Long.class).single()).isEqualTo(1);

        String today = LocalDate.now(ZoneId.of("America/Toronto")).toString();
        JsonNode report = read(admin.perform(get("/api/v1/admin/analytics/campaigns").param("from", today).param("to", today))
                .andExpect(status().isOk()));
        assertThat(report.get("rows").toString()).contains("Spring drop");
    }

    @Test
    void scheduledCampaignsStartWhenDueAndCanBePausedOrCancelled() throws Exception {
        subscriber(newEmail(), "YT", "\"NEWS\"");
        jdbc.sql("UPDATE setting SET value = '100 Queen St W, Toronto, ON M5H 2N2' WHERE setting_key = 'store.address'").update();
        Browser admin = admin();
        String yukon = "{\"provinces\":[\"YT\"]}";
        long id = read(postJson(admin, "/api/v1/admin/campaigns", campaign(yukon)).andExpect(status().isCreated())).get("id").asLong();
        String later = java.time.Instant.now().plusSeconds(3600).toString();
        postJson(admin, "/api/v1/admin/campaigns/" + id + "/schedule", "{\"at\":\"" + later + "\",\"version\":0}")
                .andExpect(jsonPath("$.status").value("SCHEDULED"));
        postJson(admin, "/api/v1/admin/campaigns/" + id + "/unschedule", "{\"version\":1}").andExpect(jsonPath("$.status").value("DRAFT"));
        postJson(admin, "/api/v1/admin/campaigns/" + id + "/schedule", "{\"at\":\"" + later + "\",\"version\":2}")
                .andExpect(jsonPath("$.status").value("SCHEDULED"));
        postJson(admin, "/api/v1/admin/campaigns/" + id + "/pause", "{\"version\":3}").andExpect(status().isConflict());

        jdbc.sql("UPDATE campaign SET scheduled_at = now() - interval '1 minute' WHERE id = :id").param("id", id).update();
        sender.startDue();
        admin.perform(get("/api/v1/admin/campaigns/" + id)).andExpect(jsonPath("$.status").value("SENDING"));
        postJson(admin, "/api/v1/admin/campaigns/" + id + "/pause", "{\"version\":3}").andExpect(jsonPath("$.status").value("PAUSED"));
        sender.sendBatch(1000);
        admin.perform(get("/api/v1/admin/campaigns/" + id)).andExpect(jsonPath("$.results.waiting").value(1));
        postJson(admin, "/api/v1/admin/campaigns/" + id + "/cancel", "{\"version\":4}").andExpect(jsonPath("$.status").value("CANCELLED"));
        sender.sendBatch(1000);
        admin.perform(get("/api/v1/admin/campaigns/" + id)).andExpect(jsonPath("$.results.queued").value(0));
        assertThat(jdbc.sql("SELECT action FROM audit_log WHERE entity_type = 'campaign' AND entity_id = :id ORDER BY id")
                .param("id", String.valueOf(id)).query(String.class).list())
                .containsExactly("campaign.create", "campaign.schedule", "campaign.unschedule", "campaign.schedule",
                        "campaign.pause", "campaign.cancel");

        // Only administrators run campaigns.
        Browser manager = new Browser(mvc);
        AuthTestSupport.signInStaff(manager, jdbc, newEmail(), "ORDER_MANAGER");
        manager.perform(get("/api/v1/admin/campaigns")).andExpect(status().isForbidden());
        manager.perform(get("/api/v1/admin/subscribers")).andExpect(status().isForbidden());
    }

    @Test
    void wishlistPriceDropsComeOnceADayInOneEmail() throws Exception {
        String email = newEmail();
        Browser b = subscriber(email, "ON", "\"PRICE_DROPS\"");
        String style = jdbc.sql("SELECT style_code FROM colourway WHERE id = :id").param("id", colourway).query(String.class).single();
        postJson(b, "/api/v1/wishlist/items", "{\"styleCode\":\"" + style + "\"}").andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT seen_price FROM wishlist_item WHERE colourway_id = :c").param("c", colourway)
                .query(java.math.BigDecimal.class).single()).isEqualByComparingTo("140.00");
        LocalDate today = LocalDate.now(ZoneId.of("America/Toronto"));

        sender.digests(today);
        assertThat(AuthTestSupport.subjects(jdbc, email)).doesNotContain("A price dropped on your wishlist");
        jdbc.sql("UPDATE colourway SET sale_price = 119.99 WHERE id = :c").param("c", colourway).update();
        sender.digests(today);
        String text = jdbc.sql("SELECT body_text FROM outbox_message WHERE recipient = :e AND subject = 'A price dropped on your wishlist'")
                .param("e", email).query(String.class).single();
        assertThat(text).contains("Mail Runner, Cloud: now $119.99 (was $140.00)", "/unsubscribe#key=");
        assertThat(jdbc.sql("SELECT seen_price FROM wishlist_item WHERE colourway_id = :c").param("c", colourway)
                .query(java.math.BigDecimal.class).single()).isEqualByComparingTo("119.99");

        // Once a day, and once per drop.
        jdbc.sql("UPDATE colourway SET sale_price = 99.99 WHERE id = :c").param("c", colourway).update();
        sender.digests(today);
        sender.digests(today.plusDays(1));
        sender.digests(today.plusDays(2));
        assertThat(AuthTestSupport.subjects(jdbc, email).stream().filter(s -> s.contains("dropped on your wishlist")).count())
                .isEqualTo(2);
    }

    @Test
    void adminsSeeSubscribersWithTheirConsentHistoryAndCanRemoveThem() throws Exception {
        String email = newEmail();
        subscriber(email, "PE", "\"NEWS\",\"RELEASES\"");
        Browser admin = admin();
        JsonNode page = read(admin.perform(get("/api/v1/admin/subscribers").param("q", email)).andExpect(status().isOk()));
        assertThat(page.get("total").asLong()).isEqualTo(1);
        long id = page.get("items").get(0).get("id").asLong();
        assertThat(page.get("items").get(0).get("topics")).hasSize(2);
        admin.perform(post("/api/v1/admin/subscribers/" + id + "/remove")).andExpect(status().isOk())
                .andExpect(jsonPath("$.subscriber.topics.length()").value(0))
                .andExpect(jsonPath("$.history[0].action").value("WITHDRAWN"))
                .andExpect(jsonPath("$.history[0].source").value("ADMIN"));
        List<String> audited = jdbc.sql("SELECT summary FROM audit_log WHERE action = 'subscriber.remove' AND entity_id = :id")
                .param("id", String.valueOf(id)).query(String.class).list();
        assertThat(audited).hasSize(1);
        assertThat(audited.get(0)).doesNotContain(email);
    }

    @Test
    void aGuestCheckoutBoxAsksForConfirmation() {
        String email = newEmail();
        subscriptions.signUp(email, Topic.NEWS, MarketingApi.Source.CHECKOUT);
        assertThat(AuthTestSupport.subjects(jdbc, email)).containsExactly("Confirm your Block & Sole emails");
        Matcher m = TOKEN.matcher(jdbc.sql("SELECT body_text FROM outbox_message WHERE recipient = :e").param("e", email)
                .query(String.class).single());
        assertThat(m.find()).isTrue();
    }
}
