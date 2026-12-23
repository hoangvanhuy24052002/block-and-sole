package com.blockandsole.catalog;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.auth.AuthTestSupport;
import java.awt.Color;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@IntegrationTest
@Import(CatalogueFixtures.class)
class CatalogueAdminTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    @Autowired CatalogueFixtures fx;

    Browser admin;
    long adminId;

    @BeforeEach
    void signIn() throws Exception {
        admin = new Browser(mvc);
        adminId = AuthTestSupport.signInStaff(admin, jdbc, newEmail(), "ADMIN");
    }

    private ResultActions send(Browser browser, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
                               String body) throws Exception {
        return browser.perform(request.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode read(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private static String brandJson(String name, String slug, boolean active, Long version) {
        return """
                {"name":"%s","slug":"%s","description":"Made for tests","featured":false,"active":%s,"version":%s}"""
                .formatted(name, slug, active, version);
    }

    private long auditCount(String action, long entityId) {
        return jdbc.sql("SELECT count(*) FROM audit_log WHERE action = :a AND entity_id = :e")
                .param("a", action).param("e", String.valueOf(entityId)).query(Long.class).single();
    }

    @Test
    void onlyStaffWithProductPermissionAndTwoStepSignInGetIn() throws Exception {
        mvc.perform(get("/api/v1/admin/brands")).andExpect(status().isUnauthorized());

        Browser customer = new Browser(mvc);
        AuthTestSupport.signUp(customer, jdbc, newEmail());
        customer.perform(get("/api/v1/admin/brands")).andExpect(status().isForbidden());

        Browser orderManager = new Browser(mvc);
        AuthTestSupport.signInStaff(orderManager, jdbc, newEmail(), "ORDER_MANAGER");
        orderManager.perform(get("/api/v1/admin/categories")).andExpect(status().isForbidden());

        // An administrator who has only entered the password has no staff permissions yet (D31).
        Browser halfway = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.register(halfway, email);
        long id = AuthTestSupport.userId(jdbc, email);
        jdbc.sql("INSERT INTO user_role (user_id, role_code) VALUES (:id, 'ADMIN')").param("id", id).update();
        AuthTestSupport.login(halfway, email, AuthTestSupport.PASSWORD, false);
        halfway.perform(get("/api/v1/admin/brands")).andExpect(status().isForbidden());

        admin.perform(get("/api/v1/admin/brands")).andExpect(status().isOk());
    }

    @Test
    void brandLifecycleIsVersionCheckedAndAudited() throws Exception {
        String slug = CatalogueFixtures.unique("brand");
        JsonNode created = read(send(admin, post("/api/v1/admin/brands"), brandJson("Kerbline " + slug, slug, true, null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.productCount").value(0)));
        long id = created.get("id").asLong();
        long version = created.get("version").asLong();
        assertThat(auditCount("brand.create", id)).isEqualTo(1);

        // Same slug again: a field error, not a server error.
        send(admin, post("/api/v1/admin/brands"), brandJson("Other " + slug, slug, true, null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("slug"));
        send(admin, post("/api/v1/admin/brands"), brandJson("Bad", "Not A Slug", true, null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("slug"));

        send(admin, put("/api/v1/admin/brands/" + id), brandJson("Kerbline Renamed " + slug, slug, true, version))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(version + 1));
        // A second save with the old version is refused: someone else changed it in between.
        send(admin, put("/api/v1/admin/brands/" + id), brandJson("Stale " + slug, slug, true, version))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_VERSION"));
        // Updates must say which version they edit.
        send(admin, put("/api/v1/admin/brands/" + id), brandJson("No version " + slug, slug, true, null))
                .andExpect(status().isBadRequest());

        String before = jdbc.sql("SELECT before_data->>'name' FROM audit_log WHERE action = 'brand.update' AND entity_id = :e")
                .param("e", String.valueOf(id)).query(String.class).single();
        assertThat(before).isEqualTo("Kerbline " + slug);

        send(admin, delete("/api/v1/admin/brands/" + id), "{\"version\":" + (version + 1) + "}")
                .andExpect(status().isNoContent());
        assertThat(auditCount("brand.delete", id)).isEqualTo(1);
        admin.perform(get("/api/v1/admin/brands/" + id)).andExpect(status().isNotFound());
    }

    @Test
    void aBrandWithProductsCannotBeDeletedAndDeactivatingItHidesThemFromTheShop() throws Exception {
        String slug = CatalogueFixtures.unique("brand");
        long brandId = fx.brand(slug, "Brand " + slug);
        fx.category("men", "Men");
        String path = "men/" + CatalogueFixtures.unique("cat");
        long categoryId = fx.category(path, "Cat " + path);
        long product = fx.product(CatalogueFixtures.unique("p"), "Visible Runner", brandId, "MEN", categoryId, "x");
        long colour = fx.colourway(product, "Black", "black", "120.00", null, 0);
        fx.sizes(colour, 3, 3, 3);
        fx.primaryImage(colour, Color.DARK_GRAY);
        fx.publish(product);

        mvc.perform(get("/api/v1/products").param("category", path)).andExpect(jsonPath("$.total").value(1));
        JsonNode brand = read(admin.perform(get("/api/v1/admin/brands/" + brandId))
                .andExpect(jsonPath("$.liveProductCount").value(1)));

        send(admin, delete("/api/v1/admin/brands/" + brandId), "{\"version\":" + brand.get("version").asLong() + "}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IN_USE"));

        send(admin, put("/api/v1/admin/brands/" + brandId),
                brandJson("Brand " + slug, slug, false, brand.get("version").asLong()))
                .andExpect(status().isOk());
        // The catalogue caches were cleared after the commit: the next shop request no longer lists it.
        mvc.perform(get("/api/v1/products").param("category", path)).andExpect(jsonPath("$.total").value(0));
        mvc.perform(get("/api/v1/products").param("brand", slug)).andExpect(status().isNotFound());
    }

    @Test
    void categoriesHaveTwoLevelsAndSubCategoriesFollowTheirDepartment() throws Exception {
        String deptSlug = CatalogueFixtures.unique("dept");
        JsonNode dept = read(send(admin, post("/api/v1/admin/categories"), """
                {"name":"Dept","slug":"%s","featured":false,"active":true}""".formatted(deptSlug))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.path").value(deptSlug)));
        long deptId = dept.get("id").asLong();

        JsonNode first = read(send(admin, post("/api/v1/admin/categories"), """
                {"name":"Trail","slug":"trail","parentId":%d,"featured":false,"active":true}""".formatted(deptId))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.path").value(deptSlug + "/trail")));
        JsonNode second = read(send(admin, post("/api/v1/admin/categories"), """
                {"name":"Court","slug":"court","parentId":%d,"featured":false,"active":true}""".formatted(deptId))
                .andExpect(status().isCreated()));
        assertThat(second.get("position").asInt()).isGreaterThan(first.get("position").asInt());

        // No third level.
        send(admin, post("/api/v1/admin/categories"), """
                {"name":"Deep","slug":"deep","parentId":%d,"featured":false,"active":true}""".formatted(first.get("id").asLong()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("parentId"));
        // Same address twice under one department.
        send(admin, post("/api/v1/admin/categories"), """
                {"name":"Trail again","slug":"trail","parentId":%d,"featured":false,"active":true}""".formatted(deptId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("slug"));

        // Renaming the department's slug moves its sub-categories.
        String renamed = CatalogueFixtures.unique("dept");
        send(admin, put("/api/v1/admin/categories/" + deptId), """
                {"name":"Dept","slug":"%s","featured":true,"active":true,"version":%d}"""
                .formatted(renamed, dept.get("version").asLong()))
                .andExpect(status().isOk());
        String trailPath = jdbc.sql("SELECT path FROM category WHERE id = :id").param("id", first.get("id").asLong())
                .query(String.class).single();
        assertThat(trailPath).isEqualTo(renamed + "/trail");

        // Move "Court" up: it swaps places with "Trail".
        read(send(admin, post("/api/v1/admin/categories/" + second.get("id").asLong() + "/move"), "{\"direction\":\"UP\"}")
                .andExpect(status().isOk()));
        var order = jdbc.sql("SELECT slug FROM category WHERE parent_id = :p ORDER BY position, id")
                .param("p", deptId).query(String.class).list();
        assertThat(order).containsExactly("court", "trail");
        assertThat(auditCount("category.move", second.get("id").asLong())).isEqualTo(1);

        // A department with sub-categories cannot be deleted.
        long deptVersion = jdbc.sql("SELECT version FROM category WHERE id = :id").param("id", deptId).query(Long.class).single();
        send(admin, delete("/api/v1/admin/categories/" + deptId), "{\"version\":" + deptVersion + "}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IN_USE"));
        // An empty sub-category can.
        long courtId = second.get("id").asLong();
        long courtVersion = jdbc.sql("SELECT version FROM category WHERE id = :id").param("id", courtId).query(Long.class).single();
        send(admin, delete("/api/v1/admin/categories/" + courtId), "{\"version\":" + courtVersion + "}")
                .andExpect(status().isNoContent());
        admin.perform(get("/api/v1/admin/categories"))
                .andExpect(jsonPath("$[*].path", hasItem(renamed + "/trail")))
                .andExpect(jsonPath("$[*].path", not(hasItem(renamed + "/court"))));
    }

    /** Review finding I50: a yes/no field left out of a request means no (Jackson 3 refuses it by default). */
    @Test
    void aYesNoFieldLeftOutMeansNo() throws Exception {
        String slug = CatalogueFixtures.unique("no-flag");
        Browser admin = new Browser(mvc);
        AuthTestSupport.signInStaff(admin, jdbc, AuthTestSupport.newEmail(), "ADMIN");
        send(admin, post("/api/v1/admin/brands"), "{\"name\":\"" + slug + "\",\"slug\":\"" + slug + "\",\"active\":true}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.featured").value(false)).andExpect(jsonPath("$.active").value(true));
    }
}
