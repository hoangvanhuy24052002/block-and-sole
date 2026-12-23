package com.blockandsole.content;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.TestImages;
import com.blockandsole.auth.AuthTestSupport;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Homepage sections, campaign photos, FAQ, footer links and policy pages (Phase 10a). */
@IntegrationTest
class ContentAdminTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;

    Browser admin;

    @BeforeEach
    void signIn() throws Exception {
        admin = new Browser(mvc);
        AuthTestSupport.signInStaff(admin, jdbc, newEmail(), "ADMIN");
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String body) throws Exception {
        return admin.perform(request.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode read(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private static String section(String type, String headline, String extra, Long version) {
        return """
                {"type":"%s","visible":true,"headline":"%s"%s,"version":%s}""".formatted(type, headline, extra, version);
    }

    private long audit(String action, String id) {
        return jdbc.sql("SELECT count(*) FROM audit_log WHERE action = :a AND entity_id = :e")
                .param("a", action).param("e", id).query(Long.class).single();
    }

    @Test
    void onlyContentManagersEditTheHomepage() throws Exception {
        mvc.perform(get("/api/v1/admin/content/sections")).andExpect(status().isUnauthorized());
        Browser customer = new Browser(mvc);
        AuthTestSupport.signUp(customer, jdbc, newEmail());
        customer.perform(get("/api/v1/admin/content/sections")).andExpect(status().isForbidden());
        customer.perform(get("/api/v1/admin/pages")).andExpect(status().isForbidden());
        Browser orders = new Browser(mvc);
        AuthTestSupport.signInStaff(orders, jdbc, newEmail(), "ORDER_MANAGER");
        orders.perform(get("/api/v1/admin/content/faq")).andExpect(status().isForbidden());
    }

    @Test
    void sectionsAreAddedEditedScheduledReorderedAndDeleted() throws Exception {
        // The product lists are on the page from the start and cannot be deleted.
        JsonNode list = read(admin.perform(get("/api/v1/admin/content/sections")).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].type", hasItem("NEW_ARRIVALS"))));
        long rail = 0;
        long railVersion = 0;
        for (JsonNode s : list) {
            if (s.get("type").asString().equals("TRENDING")) {
                rail = s.get("id").asLong();
                railVersion = s.get("version").asLong();
                assertThat(s.get("deletable").asBoolean()).isFalse();
            }
        }
        admin.perform(delete("/api/v1/admin/content/sections/" + rail).contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":" + railVersion + "}")).andExpect(status().isConflict());
        send(post("/api/v1/admin/content/sections"), section("TRENDING", "Again", "", null)).andExpect(status().isBadRequest());

        // A banner whose button leaves the store is refused; a store path is fine.
        send(post("/api/v1/admin/content/sections"), section("BANNER", "Free delivery this weekend",
                ",\"ctaLabel\":\"Shop\",\"ctaHref\":\"https://evil.example\"", null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("ctaHref"));
        send(post("/api/v1/admin/content/sections"), section("BANNER", "<b>Bold</b>", "", null)).andExpect(status().isBadRequest());
        JsonNode banner = read(send(post("/api/v1/admin/content/sections"), section("BANNER", "Free delivery this weekend",
                ",\"ctaLabel\":\"Shop the sale\",\"ctaHref\":\"/sale\",\"eyebrow\":\"Ignored\"", null))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.eyebrow").doesNotExist()));
        long id = banner.get("id").asLong();
        long version = banner.get("version").asLong();
        assertThat(audit("section.create", String.valueOf(id))).isEqualTo(1);
        mvc.perform(get("/api/v1/content/home")).andExpect(status().isOk())
                .andExpect(jsonPath("$.sections[*].headline", hasItem("Free delivery this weekend")));

        // Scheduled for later: off the homepage until then.
        send(put("/api/v1/admin/content/sections/" + id), section("BANNER", "Free delivery this weekend",
                ",\"startsAt\":\"2099-01-01T00:00:00Z\"", version))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SCHEDULED"));
        mvc.perform(get("/api/v1/content/home")).andExpect(status().isOk())
                .andExpect(jsonPath("$.sections[*].headline", not(hasItem("Free delivery this weekend"))));
        send(put("/api/v1/admin/content/sections/" + id), section("BANNER", "Stale", "", version))
                .andExpect(status().isConflict());

        // Hiding a rail takes it off the homepage.
        send(put("/api/v1/admin/content/sections/" + rail), section("TRENDING", "Trending now", "", railVersion)
                .replace("\"visible\":true", "\"visible\":false")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/content/home")).andExpect(status().isOk())
                .andExpect(jsonPath("$.sections[*].type", not(hasItem("TRENDING"))));
        send(put("/api/v1/admin/content/sections/" + rail), section("TRENDING", "Trending now", "", railVersion + 1))
                .andExpect(status().isOk());

        // Reordering needs every section; the banner moves to the top.
        List<Long> ids = new ArrayList<>();
        ids.add(id);
        read(admin.perform(get("/api/v1/admin/content/sections"))).forEach(s -> {
            if (s.get("id").asLong() != id) {
                ids.add(s.get("id").asLong());
            }
        });
        send(put("/api/v1/admin/content/sections/order"), "{\"ids\":" + ids.subList(0, 1) + "}").andExpect(status().isConflict());
        send(put("/api/v1/admin/content/sections/order"), "{\"ids\":" + ids + "}")
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(id));

        admin.perform(delete("/api/v1/admin/content/sections/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":" + (version + 1) + "}")).andExpect(status().isNoContent());
        assertThat(audit("section.delete", String.valueOf(id))).isEqualTo(1);
    }

    @Test
    void campaignPhotosNeedAltTextSourceAndLicence() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "hero.png", "image/png", TestImages.png(1200, 1000, Color.ORANGE));
        admin.perform(multipart("/api/v1/admin/content/media").file(file).param("alt", "A runner"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[*].field", hasItem("licence")));
        MockMultipartFile text = new MockMultipartFile("file", "fake.png", "image/png", "not an image".getBytes());
        admin.perform(multipart("/api/v1/admin/content/media").file(text).param("alt", "x").param("source", "Own")
                .param("licence", "Own work")).andExpect(status().isUnprocessableContent());
        JsonNode photo = read(admin.perform(multipart("/api/v1/admin/content/media").file(file).param("alt", "A runner")
                        .param("source", "Staff photo").param("licence", "Owned by Block & Sole"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.width").value(1200)));
        long assetId = photo.get("id").asLong();

        JsonNode editorial = read(send(post("/api/v1/admin/content/sections"), section("EDITORIAL", "Run season",
                ",\"primaryAssetId\":" + assetId, null)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.primary.id").value(assetId)));
        admin.perform(delete("/api/v1/admin/content/sections/" + editorial.get("id").asLong())
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":" + editorial.get("version").asLong() + "}"))
                .andExpect(status().isNoContent());
    }

    @Test
    void faqEntriesAreEditedAsPlainTextAndShownByTopic() throws Exception {
        send(post("/api/v1/admin/content/faq"), """
                {"topic":"SIZING","question":"Scripted?","answer":"<script>alert(1)</script>","visible":true}""")
                .andExpect(status().isBadRequest());
        JsonNode created = read(send(post("/api/v1/admin/content/faq"), """
                {"topic":"SIZING","question":"Do your shoes run small?","answer":"Most run true to size.","visible":true}""")
                .andExpect(status().isCreated()));
        long id = created.get("id").asLong();
        mvc.perform(get("/api/v1/content/faq")).andExpect(status().isOk())
                .andExpect(jsonPath("$.topics[*].items[*].question", hasItem("Do your shoes run small?")));

        send(put("/api/v1/admin/content/faq/" + id), """
                {"topic":"SIZING","question":"Do your shoes run small?","answer":"Most run true to size.","visible":false,"version":%d}"""
                .formatted(created.get("version").asLong())).andExpect(status().isOk());
        mvc.perform(get("/api/v1/content/faq")).andExpect(status().isOk())
                .andExpect(jsonPath("$.topics[*].items[*].question", not(hasItem("Do your shoes run small?"))));

        // Reordering one topic puts the new question first.
        List<Long> sizing = new ArrayList<>();
        sizing.add(id);
        read(admin.perform(get("/api/v1/admin/content/faq"))).forEach(f -> {
            if (f.get("topic").asString().equals("SIZING") && f.get("id").asLong() != id) {
                sizing.add(f.get("id").asLong());
            }
        });
        send(put("/api/v1/admin/content/faq/order"), "{\"ids\":" + sizing + "}").andExpect(status().isOk());
        admin.perform(delete("/api/v1/admin/content/faq/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":" + (created.get("version").asLong() + 1) + "}")).andExpect(status().isNoContent());
        assertThat(audit("faq.delete", String.valueOf(id))).isEqualTo(1);
    }

    @Test
    void footerLinksAcceptStorePathsAndHttpsOnly() throws Exception {
        send(post("/api/v1/admin/content/footer-links"), """
                {"column":"HELP","label":"Bad","href":"javascript:alert(1)","visible":true}""")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("href"));
        JsonNode link = read(send(post("/api/v1/admin/content/footer-links"), """
                {"column":"ABOUT","label":"Careers","href":"https://jobs.example.com","visible":true}""")
                .andExpect(status().isCreated()));
        mvc.perform(get("/api/v1/content/footer")).andExpect(status().isOk())
                .andExpect(jsonPath("$.columns[*].links[*].label", hasItem("Careers")));
        admin.perform(delete("/api/v1/admin/content/footer-links/" + link.get("id").asLong())
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":" + link.get("version").asLong() + "}"))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/content/footer")).andExpect(status().isOk())
                .andExpect(jsonPath("$.columns[*].links[*].label", not(hasItem("Careers"))));
    }

    @Test
    void policyPagesAreDraftsUntilMarkedReviewed() throws Exception {
        mvc.perform(get("/api/v1/content/pages/returns")).andExpect(status().isOk())
                .andExpect(jsonPath("$.legalReviewed").value(false));
        mvc.perform(get("/api/v1/content/pages/nothing")).andExpect(status().isNotFound());
        JsonNode pages = read(admin.perform(get("/api/v1/admin/pages")).andExpect(status().isOk()));
        JsonNode terms = null;
        for (JsonNode p : pages) {
            if (p.get("slug").asString().equals("terms")) {
                terms = p;
            }
        }
        assertThat(terms).isNotNull();
        String body = terms.get("body").asString();
        String title = terms.get("title").asString();
        long version = terms.get("version").asLong();
        send(put("/api/v1/admin/pages/terms"), json.writeValueAsString(java.util.Map.of("title", title,
                "body", body + "\n\n## Contact\nEmail us.", "legalReviewed", true, "version", version)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.legalReviewed").value(true));
        mvc.perform(get("/api/v1/content/pages/terms")).andExpect(status().isOk())
                .andExpect(jsonPath("$.legalReviewed").value(true));
        // Put the seeded draft back for other tests.
        send(put("/api/v1/admin/pages/terms"), json.writeValueAsString(java.util.Map.of("title", title, "body", body,
                "legalReviewed", false, "version", version + 1))).andExpect(status().isOk());
        assertThat(audit("page.update", "terms")).isGreaterThanOrEqualTo(2);
    }

    @Test
    void thePrivacyPageSaysHowLongBackupsKeepDeletedData() throws Exception {
        String[] stored = privacy();
        assertThat(stored[0]).contains("stay in our encrypted backups for up to about four months");
        assertThat(stored[1]).contains("rester dans nos sauvegardes chiffrées pendant environ quatre mois");
        assertThat(jdbc.sql("SELECT legal_reviewed FROM content_page WHERE slug = 'privacy'").query(Boolean.class).single()).isFalse();

        // Text the owner wrote is left alone, and running it twice adds nothing.
        String migration = new ClassPathResource("db/migration/V25__privacy_backups.sql").getContentAsString(StandardCharsets.UTF_8);
        jdbc.sql(migration).update();
        assertThat(privacy()).isEqualTo(stored);
        try {
            jdbc.sql("UPDATE content_page SET body = 'Our own words.', body_fr = 'Nos propres mots.' WHERE slug = 'privacy'").update();
            jdbc.sql(migration).update();
            assertThat(privacy()).containsExactly("Our own words.", "Nos propres mots.");
        } finally {
            jdbc.sql("UPDATE content_page SET body = :en, body_fr = :fr WHERE slug = 'privacy'")
                    .param("en", stored[0]).param("fr", stored[1]).update();
        }
    }

    private String[] privacy() {
        return jdbc.sql("SELECT body, body_fr FROM content_page WHERE slug = 'privacy'")
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).single();
    }

    @Test
    void aHomepageButtonCannotLeaveTheStoreThroughADoubleSlash() throws Exception {
        send(post("/api/v1/admin/content/sections"), section("BANNER", "Free delivery this weekend",
                ",\"ctaLabel\":\"Shop\",\"ctaHref\":\"//example.com\"", null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("ctaHref"));
    }
}
