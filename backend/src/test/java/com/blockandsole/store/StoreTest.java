package com.blockandsole.store;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static org.assertj.core.api.Assertions.assertThat;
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
import com.blockandsole.catalog.CatalogueFixtures;
import java.awt.Color;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Store locator and store editor (Phase 14, D93). */
@IntegrationTest
@Import(CatalogueFixtures.class)
class StoreTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    @Autowired CatalogueFixtures fx;

    private record Store(long id, String city, String slug, String area) {
    }

    /** An active store in its own invented city and postal area, not listed yet. */
    private Store store() {
        String suffix = Integer.toString(ThreadLocalRandom.current().nextInt(1_000_000), 36);
        String city = "Testville " + suffix;
        long id = jdbc.sql("""
                        INSERT INTO location (code, name, type, ships_online, city, province, active)
                        VALUES (:code, :name, 'STORE', FALSE, :city, 'NU', TRUE) RETURNING id
                        """)
                .param("code", "ST-T" + suffix.toUpperCase()).param("name", "Main Street " + suffix).param("city", city)
                .query(Long.class).single();
        // X0A … X0C are Nunavut areas no other test uses; one letter and one digit pick a unique area per run.
        String area = "X" + ThreadLocalRandom.current().nextInt(10) + (char) ('D' + ThreadLocalRandom.current().nextInt(20));
        return new Store(id, city, "store-" + suffix, area);
    }

    private Browser inventoryManager() throws Exception {
        Browser b = new Browser(mvc);
        AuthTestSupport.signInStaff(b, jdbc, newEmail(), "INVENTORY_MANAGER");
        return b;
    }

    private long version(long id) {
        return jdbc.sql("SELECT version FROM location WHERE id = :id").param("id", id).query(Long.class).single();
    }

    private void details(Browser staff, Store s, boolean listed) throws Exception {
        staff.perform(put("/api/v1/admin/stores/" + s.id()).contentType(MediaType.APPLICATION_JSON).content("""
                        {"slug":"%s","addressLine1":"12 Test Road","city":"%s","province":"NU","postalCode":"%s1b2",
                         "phone":"867-555-0100","timeZone":"America/Toronto","offersPickup":true,"listed":%s,"version":%d}
                        """.formatted(s.slug(), s.city(), s.area().toLowerCase(), listed, version(s.id()))))
                .andExpect(status().isOk());
    }

    @Test
    void staffFillInAStoreAndTheLocatorFindsItByCityAndPostalCode() throws Exception {
        Store s = store();
        Browser staff = inventoryManager();
        Browser visitor = new Browser(mvc);

        // Not listed yet: invisible.
        details(staff, s, false);
        visitor.perform(get("/api/v1/stores/" + s.slug())).andExpect(status().isNotFound());

        details(staff, s, true);
        staff.perform(put("/api/v1/admin/stores/" + s.id() + "/hours").contentType(MediaType.APPLICATION_JSON)
                        .content(week("18:00", version(s.id()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.week[6].opensAt").doesNotExist())
                .andExpect(jsonPath("$.week[0].opensAt").value("09:00"));

        // Opening after closing is refused; a stale version is refused.
        staff.perform(put("/api/v1/admin/stores/" + s.id() + "/hours").contentType(MediaType.APPLICATION_JSON)
                        .content(week("08:00", version(s.id()))))
                .andExpect(status().isBadRequest());
        staff.perform(put("/api/v1/admin/stores/" + s.id() + "/hours").contentType(MediaType.APPLICATION_JSON)
                        .content(week("18:00", 0)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));

        // Holiday hours for a closed day, then the same date again is refused.
        String holiday = "{\"date\":\"" + java.time.LocalDate.now().plusDays(30) + "\",\"note\":\"Christmas Day\"}";
        staff.perform(post("/api/v1/admin/stores/" + s.id() + "/holidays").contentType(MediaType.APPLICATION_JSON).content(holiday))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.holidays[0].note").value("Christmas Day"));
        staff.perform(post("/api/v1/admin/stores/" + s.id() + "/holidays").contentType(MediaType.APPLICATION_JSON).content(holiday))
                .andExpect(status().isBadRequest());

        // A photo, checked like product images (a 100 px image is too small).
        staff.perform(multipart("/api/v1/admin/stores/" + s.id() + "/images")
                        .file(new MockMultipartFile("file", "x.png", "image/png", TestImages.png(100, 100, Color.GRAY)))
                        .param("alt", "Shop front"))
                .andExpect(status().isUnprocessableContent());
        staff.perform(multipart("/api/v1/admin/stores/" + s.id() + "/images")
                        .file(new MockMultipartFile("file", "front.jpg", "image/jpeg", TestImages.jpeg(900, 700, Color.GRAY)))
                        .param("alt", "Shop front on Test Road"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.images[0].alt").value("Shop front on Test Road"));

        // Search by city, by postal area (first three characters) and by the wider region.
        JsonNode byCity = read(visitor.perform(get("/api/v1/stores").param("q", s.city().toUpperCase())));
        assertThat(byCity.get("matchedBy").asString()).isEqualTo("TEXT");
        assertThat(slugs(byCity)).containsExactly(s.slug());
        JsonNode first = byCity.get("stores").get(0);
        assertThat(first.get("postalCode").asString()).isEqualTo(s.area() + " 1B2");
        assertThat(first.get("directionsUrl").asString()).startsWith("https://www.google.com/maps/dir/?api=1&destination=12+Test+Road");
        assertThat(first.get("image").get("srcSet").asString()).contains("900w");

        JsonNode byArea = read(visitor.perform(get("/api/v1/stores").param("q", s.area().toLowerCase() + " 9z9")));
        assertThat(byArea.get("matchedBy").asString()).isEqualTo("POSTAL_AREA");
        assertThat(slugs(byArea)).contains(s.slug());
        JsonNode byRegion = read(visitor.perform(get("/api/v1/stores").param("q", "X9Z")));
        assertThat(byRegion.get("matchedBy").asString()).isIn("POSTAL_REGION", "POSTAL_AREA");
        assertThat(slugs(byRegion)).contains(s.slug());
        assertThat(read(visitor.perform(get("/api/v1/stores").param("q", "nowhere-at-all"))).get("matchedBy").asString())
                .isEqualTo("NONE");

        JsonNode detail = read(visitor.perform(get("/api/v1/stores/" + s.slug())));
        assertThat(detail.get("week")).hasSize(7);
        assertThat(detail.get("store").get("phone").asString()).isEqualTo("867-555-0100");

        // Every change is audited.
        List<String> actions = jdbc.sql("SELECT action FROM audit_log WHERE entity_type = 'location' AND entity_id = :id")
                .param("id", String.valueOf(s.id())).query(String.class).list();
        assertThat(actions).contains("store.update", "store.hours", "store.holiday-add", "store.image-add");

        // Customers cannot reach the editor.
        Browser customer = new Browser(mvc);
        AuthTestSupport.signUp(customer, jdbc, newEmail());
        customer.perform(get("/api/v1/admin/stores")).andExpect(status().isForbidden());

        // Removing the holiday and the photo.
        JsonNode store = read(staff.perform(get("/api/v1/admin/stores/" + s.id())));
        long holidayId = store.get("holidays").get(0).get("id").asLong();
        long imageId = store.get("images").get(0).get("id").asLong();
        staff.perform(delete("/api/v1/admin/stores/" + s.id() + "/holidays/" + holidayId)).andExpect(status().isOk());
        staff.perform(delete("/api/v1/admin/stores/" + s.id() + "/images/" + imageId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.images").isEmpty());
    }

    @Test
    void stockByStoreShowsLevelsForALiveProductOnly() throws Exception {
        Store s = store();
        details(inventoryManager(), s, true);
        String brand = CatalogueFixtures.unique("brand");
        long brandId = fx.brand(brand, "Brand " + brand);
        fx.category("men", "Men");
        long category = fx.category("men/" + CatalogueFixtures.unique("cat"), "Store test");
        String slug = CatalogueFixtures.unique("st");
        long product = fx.product(slug, "Store Runner", brandId, "MEN", category, "x");
        long colour = fx.colourway(product, "Night", "black", "120.00", null, 0);
        fx.sizes(colour, 0, 0, 0);
        fx.primaryImage(colour, Color.BLACK);
        List<Long> variants = jdbc.sql("SELECT id FROM product_variant WHERE colourway_id = :c ORDER BY size_sort")
                .param("c", colour).query(Long.class).list();
        jdbc.sql("INSERT INTO inventory (variant_id, location_id, on_hand, reserved) VALUES (:v, :l, 5, 0)")
                .param("v", variants.get(0)).param("l", s.id()).update();
        jdbc.sql("INSERT INTO inventory (variant_id, location_id, on_hand, reserved) VALUES (:v, :l, 3, 1)")
                .param("v", variants.get(1)).param("l", s.id()).update();

        Browser visitor = new Browser(mvc);
        visitor.perform(get("/api/v1/stores/" + s.slug() + "/stock").param("product", slug)).andExpect(status().isNotFound());
        fx.publish(product);
        visitor.perform(get("/api/v1/stores/" + s.slug() + "/stock").param("product", slug))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.colours[0].sizes[0].level").value("IN_STOCK"))
                .andExpect(jsonPath("$.colours[0].sizes[1].level").value("LOW"))
                .andExpect(jsonPath("$.colours[0].sizes[2].level").value("OUT"));
    }

    @Test
    void storesThatStopOfferingPickupLeaveCheckout() throws Exception {
        Store s = store();
        Browser staff = inventoryManager();
        details(staff, s, true);
        Browser shopper = new Browser(mvc);
        assertThat(read(shopper.perform(get("/api/v1/checkout/options"))).get("stores").findValuesAsString("name"))
                .contains("Main Street " + s.slug().substring(6));
        staff.perform(put("/api/v1/admin/stores/" + s.id()).contentType(MediaType.APPLICATION_JSON).content("""
                        {"slug":"%s","addressLine1":"12 Test Road","city":"%s","province":"NU","postalCode":"%s 1B2",
                         "timeZone":"America/Toronto","offersPickup":false,"listed":true,"version":%d}
                        """.formatted(s.slug(), s.city(), s.area(), version(s.id()))))
                .andExpect(status().isOk());
        assertThat(read(shopper.perform(get("/api/v1/checkout/options"))).get("stores").findValuesAsString("name"))
                .doesNotContain("Main Street " + s.slug().substring(6));
    }

    /** Monday to Saturday open, Sunday closed; {@code mondayClose} lets a test send a bad closing time. */
    private static String week(String mondayClose, long version) {
        return """
                {"days":[{"day":1,"opensAt":"09:00","closesAt":"%s"},{"day":2,"opensAt":"09:00","closesAt":"18:00"},
                 {"day":3,"opensAt":"09:00","closesAt":"18:00"},{"day":4,"opensAt":"09:00","closesAt":"18:00"},
                 {"day":5,"opensAt":"09:00","closesAt":"18:00"},{"day":6,"opensAt":"10:00","closesAt":"17:00"},
                 {"day":7}],"version":%d}""".formatted(mondayClose, version);
    }

    private JsonNode read(org.springframework.test.web.servlet.ResultActions r) throws Exception {
        return json.readTree(r.andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private static List<String> slugs(JsonNode search) {
        return search.get("stores").findValuesAsString("slug");
    }

    @Test
    void frenchNamesAndMissingAccentsAreUnderstood() throws Exception {
        Store s = store();
        details(inventoryManager(), s, true);
        String suffix = s.slug().substring(6);
        jdbc.sql("UPDATE location SET city = :c, province = 'QC' WHERE id = :id").param("c", "Trois-Rivières " + suffix).param("id", s.id()).update();
        Browser visitor = new Browser(mvc);
        for (String q : List.of("Québec", "quebec", "trois rivieres " + suffix, "Trois-Rivières " + suffix)) {
            assertThat(slugs(read(visitor.perform(get("/api/v1/stores").param("q", q)).andExpect(status().isOk())))).as(q).contains(s.slug());
        }
        jdbc.sql("UPDATE location SET province = 'BC' WHERE id = :id").param("id", s.id()).update();
        assertThat(slugs(read(visitor.perform(get("/api/v1/stores").param("q", "colombie-britannique"))))).contains(s.slug());
        jdbc.sql("UPDATE location SET province = 'PE' WHERE id = :id").param("id", s.id()).update();
        assertThat(slugs(read(visitor.perform(get("/api/v1/stores").param("q", "ile du prince"))))).contains(s.slug());
    }
}
