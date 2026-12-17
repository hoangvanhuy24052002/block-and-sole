package com.blockandsole.settings;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.auth.AuthTestSupport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** The admin Settings screen (Phase 10a): validation, all-or-nothing saves, versions, audit, no secrets. */
@IntegrationTest
class SettingsAdminTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    @Autowired CacheManager caches;

    Browser admin;
    final Map<String, String> original = new HashMap<>();

    @BeforeEach
    void signIn() throws Exception {
        admin = new Browser(mvc);
        AuthTestSupport.signInStaff(admin, jdbc, newEmail(), "ADMIN");
        jdbc.sql("SELECT setting_key, value FROM setting").query((rs, n) -> original.put(rs.getString(1), rs.getString(2))).list();
    }

    /** Settings are store-wide: put back whatever a test changed. */
    @AfterEach
    void restore() {
        original.forEach((k, v) -> jdbc.sql("UPDATE setting SET value = :v WHERE setting_key = :k AND value <> :v")
                .param("v", v).param("k", k).update());
        caches.getCache("site-info").clear();
    }

    private JsonNode view() throws Exception {
        return json.readTree(admin.perform(get("/api/v1/admin/settings")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private long version(JsonNode view, String key) {
        for (JsonNode s : view.get("settings")) {
            if (s.get("key").asText().equals(key)) {
                return s.get("version").asLong();
            }
        }
        throw new AssertionError("No setting " + key);
    }

    private ResultActions save(String changes) throws Exception {
        return admin.perform(put("/api/v1/admin/settings").contentType(MediaType.APPLICATION_JSON)
                .content("{\"changes\":[" + changes + "]}"));
    }

    private static String change(String key, String value, long version) {
        return "{\"key\":\"%s\",\"value\":\"%s\",\"version\":%d}".formatted(key, value, version);
    }

    @Test
    void onlySettingsManagersGetIn() throws Exception {
        mvc.perform(get("/api/v1/admin/settings")).andExpect(status().isUnauthorized());
        Browser inventory = new Browser(mvc);
        AuthTestSupport.signInStaff(inventory, jdbc, newEmail(), "INVENTORY_MANAGER");
        inventory.perform(get("/api/v1/admin/settings")).andExpect(status().isForbidden());
    }

    @Test
    void showsWhetherServicesAreSetUpButNeverTheirSecrets() throws Exception {
        String body = admin.perform(get("/api/v1/admin/settings")).andExpect(status().isOk())
                .andExpect(jsonPath("$.integrations.paymentConfigured").isBoolean())
                .andExpect(jsonPath("$.integrations.imageStorage").value("LOCAL"))
                .andExpect(jsonPath("$.settings[*].key", hasItem("inventory.low-stock-threshold")))
                .andExpect(jsonPath("$.settings[*].key", not(hasItem("store.slogan-secret"))))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContainIgnoringCase("sk_test").doesNotContainIgnoringCase("whsec_")
                .doesNotContain("mfa-encryption");
    }

    @Test
    void savesAreCheckedAllOrNothingAndAudited() throws Exception {
        JsonNode v = view();
        long standard = version(v, "shipping.standard-price");
        long phone = version(v, "store.phone");
        long instagram = version(v, "social.instagram");

        // One bad value refuses the whole save, with an error on that field.
        save(change("shipping.standard-price", "12.5", standard) + "," + change("social.instagram", "http://insecure.example", instagram))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("social.instagram"));
        assertThat(value("shipping.standard-price")).isEqualTo(original.get("shipping.standard-price"));
        save(change("store.currency", "USD", version(v, "store.currency"))).andExpect(status().isBadRequest());
        save(change("store.secret", "x", 0)).andExpect(status().isBadRequest());
        save(change("inventory.low-stock-threshold", "-1", version(v, "inventory.low-stock-threshold")))
                .andExpect(status().isBadRequest());

        save(change("shipping.standard-price", "12.5", standard) + ","
                + change("store.phone", "+1 416 555 0100", phone) + ","
                + change("social.instagram", "https://www.instagram.com/blockandsole.test", instagram))
                .andExpect(status().isOk());
        assertThat(value("shipping.standard-price")).isEqualTo("12.50");
        Long audits = jdbc.sql("SELECT count(*) FROM audit_log WHERE action = 'settings.update' AND jsonb_exists(after_data, 'store.phone')")
                .query(Long.class).single();
        assertThat(audits).isPositive();

        // The storefront shell shows the new details at once (cache cleared after commit).
        mvc.perform(get("/api/v1/site")).andExpect(status().isOk())
                .andExpect(jsonPath("$.phone").value("+1 416 555 0100"))
                .andExpect(jsonPath("$.social[0].network").value("instagram"));

        // A second save with the versions loaded before is refused.
        save(change("shipping.standard-price", "13.00", standard)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_VERSION"));
    }

    private String value(String key) {
        return jdbc.sql("SELECT value FROM setting WHERE setting_key = :k").param("k", key).query(String.class).single();
    }
}
