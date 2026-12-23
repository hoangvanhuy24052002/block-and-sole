package com.blockandsole.catalog;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static com.blockandsole.catalog.CatalogueFixtures.unique;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasItem;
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
import com.blockandsole.catalog.ProductAdminApi.ColourwayInput;
import com.blockandsole.catalog.ProductAdminService.Access;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.storage.LocalStorageService;
import com.blockandsole.shared.storage.StorageService;
import java.awt.Color;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Admin products: the add-a-shoe flow, publish rules, image manager, permissions, bulk prices, CSV and logos. */
@IntegrationTest
@Import(CatalogueFixtures.class)
class ProductAdminTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    @Autowired CatalogueFixtures fx;
    @Autowired ProductImageAdminService imageAdmin;
    @Autowired ColourwayAdminService colourAdmin;
    @Autowired ImageCleanupJob cleanup;
    @Autowired StorageService storage;
    @Autowired com.blockandsole.inventory.StockService stock;

    Browser admin;
    long adminId;
    long brandId;
    String brandSlug;
    long categoryId;
    String categoryPath;

    @BeforeEach
    void setUp() throws Exception {
        admin = new Browser(mvc);
        adminId = AuthTestSupport.signInStaff(admin, jdbc, newEmail(), "ADMIN");
        brandSlug = unique("pa-brand");
        brandId = fx.brand(brandSlug, unique("PA Brand"));
        categoryPath = unique("pa-cat");
        categoryId = fx.category(categoryPath, "Admin test shoes");
    }

    // --- helpers --------------------------------------------------------------------------------

    private ResultActions send(MockHttpServletRequestBuilder request, String body) throws Exception {
        return admin.perform(request.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode read(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private String productJson(String name, Long version) {
        return """
                {"name":"%s","slug":"","brandId":%d,"gender":"MEN","taxCategory":"FOOTWEAR_ADULT","categoryIds":[%d],
                 "description":"A test shoe.","waterproof":false,"featured":false,"tags":["test"],"version":%s}"""
                .formatted(name, brandId, categoryId, version);
    }

    private static String colourJson(String code, String name, String price, String sale, Long version) {
        return """
                {"styleCode":"%s","name":"%s","filterColour":"black","regularPrice":%s,"salePrice":%s,"costPrice":50,
                 "active":true,"version":%s}""".formatted(code, name, price, sale, version);
    }

    private JsonNode upload(long colourwayId, byte[] bytes, String filename) throws Exception {
        return read(admin.perform(multipart("/api/v1/admin/colourways/" + colourwayId + "/images")
                .file(new MockMultipartFile("file", filename, "image/png", bytes))).andExpect(status().isCreated()));
    }

    private long location() {
        return jdbc.sql("""
                        INSERT INTO location (code, name, type, ships_online) VALUES ('WH-TEST', 'Test warehouse', 'WAREHOUSE', TRUE)
                        ON CONFLICT (code) DO UPDATE SET name = EXCLUDED.name RETURNING id
                        """).query(Long.class).single();
    }

    private long audits(String action, Object entityId) {
        return jdbc.sql("SELECT count(*) FROM audit_log WHERE action = :a AND entity_id = :e")
                .param("a", action).param("e", String.valueOf(entityId)).query(Long.class).single();
    }

    /** A draft with one colour, sizes 9 to 10, a primary image with alt text and stock: ready to publish. */
    private JsonNode readyDraft(String name) throws Exception {
        JsonNode p = read(send(post("/api/v1/admin/products"), productJson(name, null)).andExpect(status().isCreated()));
        long id = p.get("id").asLong();
        p = read(send(post("/api/v1/admin/products/" + id + "/colourways"),
                colourJson(unique("PA").toUpperCase(), "Night", "120.00", "null", null)).andExpect(status().isCreated()));
        long colour = p.at("/colourways/0/id").asLong();
        send(post("/api/v1/admin/colourways/" + colour + "/sizes"),
                "{\"sizeSystem\":\"US_M\",\"from\":\"9\",\"to\":\"10\",\"width\":\"STANDARD\"}").andExpect(status().isOk());
        p = upload(colour, TestImages.png(1200, 1200, Color.LIGHT_GRAY), "side.png");
        JsonNode image = p.at("/colourways/0/images/0");
        return read(send(put("/api/v1/admin/images/" + image.get("id").asLong()),
                "{\"imageType\":\"MAIN\",\"altText\":\"" + name + " in black, side view\",\"illustrative\":false,\"version\":"
                        + image.get("version").asLong() + "}").andExpect(status().isOk()));
    }

    private JsonNode publish(JsonNode product) throws Exception {
        return read(send(post("/api/v1/admin/products/" + product.get("id").asLong() + "/status"),
                "{\"status\":\"ACTIVE\",\"version\":" + product.get("version").asLong() + "}").andExpect(status().isOk()));
    }

    // --- the add-a-shoe flow --------------------------------------------------------------------

    @Test
    void addAShoeIsBlockedUntilCompleteThenAppearsInTheShopOnTheNextLoad() throws Exception {
        JsonNode p = read(send(post("/api/v1/admin/products"), productJson("Ridge Runner", null)).andExpect(status().isCreated()));
        long id = p.get("id").asLong();
        String slug = p.get("slug").asString();
        assertThat(slug).startsWith("ridge-runner");
        assertThat(p.get("status").asString()).isEqualTo("DRAFT");

        // Publishing an empty draft is refused on the server, with a checklist pointing at the steps.
        send(post("/api/v1/admin/products/" + id + "/status"), "{\"status\":\"ACTIVE\",\"version\":0}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PUBLISH_BLOCKED"))
                .andExpect(jsonPath("$.errors[*].field", hasItem("colours")));

        String code = unique("RR").toUpperCase();
        p = read(send(post("/api/v1/admin/products/" + id + "/colourways"), colourJson(code, "Granite", "139.99", "119.99", null))
                .andExpect(status().isCreated()));
        long colour = p.at("/colourways/0/id").asLong();
        assertThat(p.at("/colourways/0/costPrice").decimalValue()).isEqualByComparingTo("50");

        // Size-run generator: 9 to 10 in US men's is 9, 9.5 and 10, with SKUs from the style code.
        p = read(send(post("/api/v1/admin/colourways/" + colour + "/sizes"),
                "{\"sizeSystem\":\"US_M\",\"from\":\"9\",\"to\":\"10\",\"width\":\"STANDARD\",\"weightGrams\":800}")
                .andExpect(status().isOk()));
        JsonNode variants = p.at("/colourways/0/variants");
        assertThat(variants).hasSize(3);
        assertThat(variants.get(1).get("sku").asString()).isEqualTo(code + "-9_5");

        // An image without alt text is not enough.
        p = upload(colour, TestImages.png(1200, 1300, Color.ORANGE), "granite.png");
        JsonNode image = p.at("/colourways/0/images/0");
        assertThat(image.get("primary").asBoolean()).isTrue();
        assertThat(image.get("type").asString()).isEqualTo("MAIN");
        assertThat(image.get("width").asInt()).isEqualTo(1200);
        send(post("/api/v1/admin/products/" + id + "/status"), "{\"status\":\"ACTIVE\",\"version\":0}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[*].field", hasItem("images")));
        p = read(send(put("/api/v1/admin/images/" + image.get("id").asLong()),
                "{\"imageType\":\"SIDE\",\"altText\":\"Ridge Runner in Granite, side view\",\"illustrative\":false,\"version\":"
                        + image.get("version").asLong() + "}").andExpect(status().isOk()));
        assertThat(p.get("checklist")).isEmpty();

        // Stock per size and location; zero is allowed and shows as sold out.
        long location = location();
        long size9 = variants.get(0).get("id").asLong();
        long size10 = variants.get(2).get("id").asLong();
        p = read(send(put("/api/v1/admin/colourways/" + colour + "/stock"),
                "{\"locationId\":" + location + ",\"quantities\":[{\"variantId\":" + size9 + ",\"onHand\":4,\"seenOnHand\":0},{\"variantId\":"
                        + size10 + ",\"onHand\":0,\"seenOnHand\":0}]}").andExpect(status().isOk()));
        assertThat(p.at("/colourways/0/variants/0/stock/0/onHand").asInt()).isEqualTo(4);
        assertThat(jdbc.sql("SELECT reason || ':' || on_hand_change || ':' || user_id FROM stock_movement WHERE variant_id = :v")
                .param("v", size9).query(String.class).list()).containsExactly("OPENING_BALANCE:4:" + adminId);

        // Not in the shop while it is a draft.
        mvc.perform(get("/api/v1/products/" + slug)).andExpect(status().isNotFound());

        p = publish(p);
        assertThat(p.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(p.get("publishedAt").isNull()).isFalse();
        mvc.perform(get("/api/v1/products/" + slug)).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Ridge Runner"));
        mvc.perform(get("/api/v1/products").param("brand", brandSlug)).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));

        for (String action : List.of("product.create", "product.status")) {
            assertThat(audits(action, id)).as(action).isEqualTo(1);
        }
        assertThat(audits("colourway.create", colour)).isEqualTo(1);
        assertThat(audits("colourway.sizes", colour)).isEqualTo(1);
        assertThat(audits("stock.set", colour)).isEqualTo(1);
        assertThat(audits("image.update", image.get("id").asLong())).isEqualTo(1);
    }

    @Test
    void comingSoonNeedsAFutureReleaseDateAndLiveProductsKeepMeetingTheRules() throws Exception {
        JsonNode p = readyDraft("Launch Racer");
        long id = p.get("id").asLong();
        send(post("/api/v1/admin/products/" + id + "/status"), "{\"status\":\"COMING_SOON\",\"version\":" + p.get("version") + "}")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[*].code", hasItem("release")));

        p = publish(p);
        JsonNode colour = p.at("/colourways/0");
        // Turning off the only colour of a live product would leave nothing to show: refused, nothing changes.
        send(put("/api/v1/admin/colourways/" + colour.get("id").asLong()),
                colourJson(colour.get("styleCode").asString(), "Night", "120.00", "null", colour.get("version").asLong())
                        .replace("\"active\":true", "\"active\":false"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PUBLISH_BLOCKED"));
        assertThat(jdbc.sql("SELECT active FROM colourway WHERE id = :id").param("id", colour.get("id").asLong())
                .query(Boolean.class).single()).isTrue();

        // A product that was published can only be archived, never deleted.
        send(delete("/api/v1/admin/products/" + id), "{\"version\":" + p.get("version") + "}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IN_USE"));
        p = read(send(post("/api/v1/admin/products/" + id + "/status"), "{\"status\":\"ARCHIVED\",\"version\":" + p.get("version") + "}")
                .andExpect(status().isOk()));
        assertThat(p.get("status").asString()).isEqualTo("ARCHIVED");
        mvc.perform(get("/api/v1/products/" + p.get("slug").asString())).andExpect(status().isNotFound());

        // Stale edits are refused.
        send(put("/api/v1/admin/products/" + id), productJson("Launch Racer 2", 0L))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
    }

    @Test
    void duplicateMakesADraftWithoutImagesAndDraftsCanBeDeleted() throws Exception {
        JsonNode source = readyDraft("Twin Peak");
        JsonNode copy = read(admin.perform(post("/api/v1/admin/products/" + source.get("id").asLong() + "/duplicate"))
                .andExpect(status().isCreated()));
        assertThat(copy.get("name").asString()).isEqualTo("Twin Peak (copy)");
        assertThat(copy.get("status").asString()).isEqualTo("DRAFT");
        assertThat(copy.get("categoryIds")).hasSize(1);
        JsonNode colour = copy.at("/colourways/0");
        assertThat(colour.get("styleCode").asString()).isEqualTo(source.at("/colourways/0/styleCode").asString() + "-C2");
        assertThat(colour.get("variants")).hasSize(3);
        assertThat(colour.get("images")).isEmpty();
        assertThat(copy.get("deletable").asBoolean()).isTrue();

        long copyId = copy.get("id").asLong();
        send(delete("/api/v1/admin/products/" + copyId), "{\"version\":" + copy.get("version") + "}").andExpect(status().isNoContent());
        assertThat(jdbc.sql("SELECT count(*) FROM product WHERE id = :id").param("id", copyId).query(Long.class).single()).isZero();
        assertThat(audits("product.delete", copyId)).isEqualTo(1);
    }

    // --- permissions ----------------------------------------------------------------------------

    @Test
    void staffWithoutProductPermissionCannotUploadOrEdit() throws Exception {
        JsonNode p = readyDraft("Locked Shoe");
        long colour = p.at("/colourways/0/id").asLong();
        MockMultipartFile file = new MockMultipartFile("file", "a.png", "image/png", TestImages.png(1200, 1200, Color.RED));

        new Browser(mvc).perform(multipart("/api/v1/admin/colourways/" + colour + "/images").file(file)).andExpect(status().isUnauthorized());
        Browser customer = new Browser(mvc);
        AuthTestSupport.signUp(customer, jdbc, newEmail());
        customer.perform(multipart("/api/v1/admin/colourways/" + colour + "/images").file(file)).andExpect(status().isForbidden());
        Browser inventory = new Browser(mvc);
        AuthTestSupport.signInStaff(inventory, jdbc, newEmail(), "INVENTORY_MANAGER");
        inventory.perform(multipart("/api/v1/admin/colourways/" + colour + "/images").file(file)).andExpect(status().isForbidden());
        inventory.perform(get("/api/v1/admin/products")).andExpect(status().isForbidden());

        // Changing the price of a saved colour needs pricing.manage; cost prices need cost.view.
        long colourId = colour;
        JsonNode c = p.at("/colourways/0");
        ColourwayInput cheaper = new ColourwayInput(c.get("styleCode").asString(), "Night", "black", new BigDecimal("99.00"),
                null, null, null, null, true, c.get("version").asLong());
        assertThatThrownBy(() -> colourAdmin.update(colourId, cheaper, new Access(false, false), adminId))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.ACCESS_DENIED));
        ColourwayInput renamed = new ColourwayInput(c.get("styleCode").asString(), "Midnight", "black", new BigDecimal("120.00"),
                null, null, null, new BigDecimal("1.00"), true, c.get("version").asLong());
        colourAdmin.update(colourId, renamed, new Access(false, false), adminId);
        assertThat(jdbc.sql("SELECT name || ':' || cost_price FROM colourway WHERE id = :id").param("id", colourId)
                .query(String.class).single()).isEqualTo("Midnight:50.00");
    }

    // --- images ---------------------------------------------------------------------------------

    @Test
    void aRenamedNonImageFileIsRefusedAndNothingIsStored() throws Exception {
        JsonNode p = read(send(post("/api/v1/admin/products"), productJson("Fake Photo", null)).andExpect(status().isCreated()));
        p = read(send(post("/api/v1/admin/products/" + p.get("id").asLong() + "/colourways"),
                colourJson(unique("FP").toUpperCase(), "Red", "80", "null", null)).andExpect(status().isCreated()));
        long colour = p.at("/colourways/0/id").asLong();
        byte[] text = "<svg xmlns='http://www.w3.org/2000/svg'></svg> not really a photo".getBytes(StandardCharsets.UTF_8);
        admin.perform(multipart("/api/v1/admin/colourways/" + colour + "/images")
                        .file(new MockMultipartFile("file", "shoe.jpg", "image/jpeg", text)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IMAGE_REJECTED"));
        admin.perform(multipart("/api/v1/admin/colourways/" + colour + "/images")
                        .file(new MockMultipartFile("file", "small.png", "image/png", TestImages.png(600, 600, Color.RED))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("1000")));
        assertThat(jdbc.sql("SELECT count(*) FROM product_image WHERE colourway_id = :c").param("c", colour)
                .query(Long.class).single()).isZero();
    }

    @Test
    void twoSimultaneousPrimaryRequestsLeaveOnePrimaryImage() throws Exception {
        JsonNode p = readyDraft("Race Condition");
        long colour = p.at("/colourways/0/id").asLong();
        p = upload(colour, TestImages.png(1200, 1200, Color.BLUE), "second.png");
        long first = p.at("/colourways/0/images/0/id").asLong();
        long second = p.at("/colourways/0/images/1/id").asLong();
        p = upload(colour, TestImages.png(1200, 1200, Color.GREEN), "third.png");
        long third = p.at("/colourways/0/images/2/id").asLong();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> results = new ArrayList<>();
        for (long imageId : List.of(second, third)) {
            results.add(pool.submit(() -> {
                start.await();
                return imageAdmin.makePrimary(imageId, adminId);
            }));
        }
        start.countDown();
        for (Future<Long> f : results) {
            f.get(30, TimeUnit.SECONDS);
        }
        pool.shutdown();
        List<Long> primaries = jdbc.sql("SELECT id FROM product_image WHERE colourway_id = :c AND is_primary AND deleted_at IS NULL")
                .param("c", colour).query(Long.class).list();
        assertThat(primaries).hasSize(1).doesNotContain(first);
    }

    @Test
    void replaceKeepsPlaceReorderMovesAndDeletedFilesAreCleanedUpLater() throws Exception {
        JsonNode p = publish(readyDraft("Gallery Shoe"));
        long id = p.get("id").asLong();
        long colour = p.at("/colourways/0/id").asLong();
        p = upload(colour, TestImages.png(1300, 1300, Color.CYAN), "back.png");
        JsonNode primary = p.at("/colourways/0/images/0");
        JsonNode back = p.at("/colourways/0/images/1");
        assertThat(back.get("type").asString()).isEqualTo("GALLERY");
        assertThat(back.get("primary").asBoolean()).isFalse();

        // The primary image of a live product cannot be deleted until another is chosen.
        send(delete("/api/v1/admin/images/" + primary.get("id").asLong()), "{\"version\":" + primary.get("version") + "}")
                .andExpect(status().isConflict());

        // Replace keeps position, type, alt text and the primary flag.
        p = read(admin.perform(multipart("/api/v1/admin/images/" + primary.get("id").asLong() + "/replace")
                .file(new MockMultipartFile("file", "new.jpg", "image/jpeg", TestImages.jpeg(1400, 1400, Color.MAGENTA))))
                .andExpect(status().isOk()));
        JsonNode replaced = p.at("/colourways/0/images/0");
        assertThat(replaced.get("id").asLong()).isNotEqualTo(primary.get("id").asLong());
        assertThat(replaced.get("position").asInt()).isEqualTo(primary.get("position").asInt());
        assertThat(replaced.get("type").asString()).isEqualTo("MAIN");
        assertThat(replaced.get("altText").asString()).isEqualTo(primary.get("altText").asString());
        assertThat(replaced.get("primary").asBoolean()).isTrue();
        assertThat(replaced.get("format").asString()).isEqualTo("jpeg");
        assertThat(p.at("/colourways/0/images")).hasSize(2);

        // Reorder: the gallery image first.
        p = read(send(put("/api/v1/admin/colourways/" + colour + "/images/order"),
                "{\"imageIds\":[" + back.get("id").asLong() + "," + replaced.get("id").asLong() + "]}").andExpect(status().isOk()));
        assertThat(p.at("/colourways/0/images/0/id").asLong()).isEqualTo(back.get("id").asLong());
        send(put("/api/v1/admin/colourways/" + colour + "/images/order"), "{\"imageIds\":[" + back.get("id").asLong() + "]}")
                .andExpect(status().isConflict());

        // Copy to a second colour (which then has a primary), then delete the original gallery image.
        p = read(send(post("/api/v1/admin/products/" + id + "/colourways"),
                colourJson(unique("GS").toUpperCase(), "Sand", "120.00", "null", null).replace("\"active\":true", "\"active\":false"))
                .andExpect(status().isCreated()));
        long sand = p.at("/colourways/1/id").asLong();
        p = read(send(post("/api/v1/admin/images/" + back.get("id").asLong() + "/transfer"),
                "{\"colourwayId\":" + sand + ",\"mode\":\"COPY\"}").andExpect(status().isOk()));
        assertThat(p.at("/colourways/1/images/0/primary").asBoolean()).isTrue();

        JsonNode current = p.at("/colourways/0/images/0");
        send(delete("/api/v1/admin/images/" + current.get("id").asLong()), "{\"version\":" + current.get("version") + "}")
                .andExpect(status().isOk());
        String key = jdbc.sql("SELECT storage_key FROM product_image WHERE id = :id").param("id", current.get("id").asLong())
                .query(String.class).single();
        LocalStorageService local = (LocalStorageService) storage;
        assertThat(local.exists(key)).isTrue();

        // Hidden at once, file removed by the job after the grace period.
        assertThat(cleanup.run()).isZero();
        jdbc.sql("UPDATE product_image SET deleted_at = now() - INTERVAL '2 days' WHERE id = :id")
                .param("id", current.get("id").asLong()).update();
        cleanup.run();
        assertThat(local.exists(key)).isFalse();
        assertThat(jdbc.sql("SELECT file_removed_at IS NOT NULL FROM product_image WHERE id = :id")
                .param("id", current.get("id").asLong()).query(Boolean.class).single()).isTrue();

        for (String action : List.of("image.replace", "image.copy", "image.delete")) {
            assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE action = :a").param("a", action).query(Long.class).single())
                    .as(action).isPositive();
        }
    }

    @Test
    void missingImagesListShowsColoursThatNeedWork() throws Exception {
        JsonNode p = read(send(post("/api/v1/admin/products"), productJson("No Photo Yet", null)).andExpect(status().isCreated()));
        p = read(send(post("/api/v1/admin/products/" + p.get("id").asLong() + "/colourways"),
                colourJson(unique("NP").toUpperCase(), "Bare", "80", "null", null)).andExpect(status().isCreated()));
        long colour = p.at("/colourways/0/id").asLong();
        JsonNode issues = read(admin.perform(get("/api/v1/admin/image-issues").param("pageSize", "100")).andExpect(status().isOk()));
        JsonNode mine = null;
        for (JsonNode item : issues.get("items")) {
            if (item.get("colourwayId").asLong() == colour) {
                mine = item;
            }
        }
        assertThat(mine).isNotNull();
        assertThat(mine.get("noPrimary").asBoolean()).isTrue();
    }

    // --- bulk prices ----------------------------------------------------------------------------

    @Test
    void bulkPriceIsPreviewedThenAppliedAllOrNothing() throws Exception {
        JsonNode p = readyDraft("Price Test");
        long id = p.get("id").asLong();
        long colour = p.at("/colourways/0/id").asLong();

        JsonNode preview = read(send(post("/api/v1/admin/products/bulk-price"),
                "{\"productIds\":[" + id + "],\"mode\":\"PERCENT_OFF\",\"value\":25,\"apply\":false}").andExpect(status().isOk()));
        assertThat(preview.get("applied").asBoolean()).isFalse();
        assertThat(preview.at("/rows/0/after/salePrice").decimalValue()).isEqualByComparingTo("90.00");
        assertThat(jdbc.sql("SELECT sale_price FROM colourway WHERE id = :id").param("id", colour).query(BigDecimal.class)
                .optional()).isEmpty();

        send(post("/api/v1/admin/products/bulk-price"), "{\"productIds\":[" + id + "],\"mode\":\"SALE_PRICE\",\"value\":150,\"apply\":true}")
                .andExpect(status().isBadRequest());
        assertThat(jdbc.sql("SELECT sale_price FROM colourway WHERE id = :id").param("id", colour).query(BigDecimal.class)
                .optional()).isEmpty();

        JsonNode applied = read(send(post("/api/v1/admin/products/bulk-price"),
                "{\"productIds\":[" + id + "],\"mode\":\"PERCENT_OFF\",\"value\":25,\"apply\":true}").andExpect(status().isOk()));
        assertThat(applied.get("applied").asBoolean()).isTrue();
        assertThat(applied.get("changed").asInt()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT sale_price FROM colourway WHERE id = :id").param("id", colour).query(BigDecimal.class)
                .single()).isEqualByComparingTo("90.00");
        assertThat(audits("colourway.price", colour)).isEqualTo(1);
    }

    // --- CSV ------------------------------------------------------------------------------------

    @Test
    void csvExportGuardsFormulasAndImportPreviewsThenCreatesDrafts() throws Exception {
        JsonNode p = readyDraft("=HYPERLINK(\\\"x\\\")");
        String exported = admin.perform(get("/api/v1/admin/products/export.csv")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(exported).startsWith("﻿product_slug,product_name");
        assertThat(exported).contains("\"'=HYPERLINK(\"\"x\"\")\"");
        assertThat(exported).contains(p.at("/colourways/0/styleCode").asString() + "-9_5");

        String style = unique("CSV").toUpperCase();
        String slug = unique("csv-shoe");
        String header = "product_slug,product_name,brand_slug,gender,age_group,tax_category,categories,style_code,colour_name,"
                + "filter_colour,regular_price,sale_price,sale_starts_at,sale_ends_at,cost_price,sku,size_system,size,width,barcode,weight_grams\n";
        String bad = header
                + slug + "-x,Csv Shoe,no-such-brand,MEN,,FOOTWEAR_ADULT," + categoryPath + ",,,,,,,,,,,,,,\n"
                + slug + ",Csv Shoe," + brandSlug + ",MEN,,FOOTWEAR_ADULT," + categoryPath + "," + style + "-A,Black,black,100,120,,,,"
                + style + "-A-9,US_M,9,,,\n"
                + slug + ",Csv Shoe," + brandSlug + ",MEN,,FOOTWEAR_ADULT," + categoryPath + "," + style + "-B,Black,black,100,,,,,"
                + style + "-B-99,US_M,99,,,\n";
        JsonNode result = read(admin.perform(multipart("/api/v1/admin/products/import")
                .file(new MockMultipartFile("file", "p.csv", "text/csv", bad.getBytes(StandardCharsets.UTF_8))).param("apply", "true"))
                .andExpect(status().isOk()));
        assertThat(result.get("applied").asBoolean()).isFalse();
        List<String> problems = new ArrayList<>();
        result.get("errors").forEach(e -> problems.add(e.get("line").asInt() + ":" + e.get("column").asString()));
        assertThat(problems).contains("2:brand_slug", "3:sale_price", "4:size");
        assertThat(jdbc.sql("SELECT count(*) FROM product WHERE slug = :s").param("s", slug).query(Long.class).single()).isZero();

        String good = header
                + slug + ",Csv Shoe," + brandSlug + ",MEN,,FOOTWEAR_ADULT," + categoryPath + "," + style + ",Black,black,100,80,,,,"
                + style + "-9,US_M,9,,012345678905,700\n"
                + slug + ",Csv Shoe," + brandSlug + ",MEN,,FOOTWEAR_ADULT," + categoryPath + "," + style + ",Black,black,100,80,,,,"
                + style + "-10,US_M,10,,,700\n";
        MockMultipartFile file = new MockMultipartFile("file", "p.csv", "text/csv", good.getBytes(StandardCharsets.UTF_8));
        JsonNode previewed = read(admin.perform(multipart("/api/v1/admin/products/import").file(file)).andExpect(status().isOk()));
        assertThat(previewed.get("errors")).isEmpty();
        assertThat(previewed.at("/counts/productsCreated").asInt()).isEqualTo(1);
        assertThat(previewed.at("/counts/sizesCreated").asInt()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT count(*) FROM product WHERE slug = :s").param("s", slug).query(Long.class).single()).isZero();

        JsonNode applied = read(admin.perform(multipart("/api/v1/admin/products/import").file(file).param("apply", "true"))
                .andExpect(status().isOk()));
        assertThat(applied.get("applied").asBoolean()).isTrue();
        assertThat(jdbc.sql("SELECT status FROM product WHERE slug = :s").param("s", slug).query(String.class).single())
                .isEqualTo("DRAFT");
        assertThat(jdbc.sql("SELECT count(*) FROM product_variant WHERE sku LIKE :s").param("s", style + "-%")
                .query(Long.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE action = 'product.import'").query(Long.class).single()).isPositive();

        // Importing the same file again changes nothing.
        JsonNode again = read(admin.perform(multipart("/api/v1/admin/products/import").file(file)).andExpect(status().isOk()));
        assertThat(again.at("/counts/productsCreated").asInt() + again.at("/counts/productsUpdated").asInt()
                + again.at("/counts/sizesCreated").asInt() + again.at("/counts/sizesUpdated").asInt()).isZero();
    }

    // --- brand logos ----------------------------------------------------------------------------

    @Test
    void brandLogoNeedsAPermissionNoteAndShowsInTheBrandDirectory() throws Exception {
        publish(readyDraft("Logo Shoe"));
        MockMultipartFile logo = new MockMultipartFile("file", "logo.png", "image/png", TestImages.png(400, 240, Color.BLACK));
        admin.perform(multipart("/api/v1/admin/brands/" + brandId + "/logo").file(logo).param("permission", " "))
                .andExpect(status().isBadRequest());
        JsonNode brand = read(admin.perform(multipart("/api/v1/admin/brands/" + brandId + "/logo").file(logo)
                .param("permission", "Written permission from the brand, 2026-12-01")).andExpect(status().isOk()));
        assertThat(brand.at("/logo/width").asInt()).isEqualTo(400);
        JsonNode directory = read(mvc.perform(get("/api/v1/brands")).andExpect(status().isOk()));
        boolean found = false;
        for (JsonNode entry : directory.get("brands")) {
            if (entry.get("slug").asString().equals(brandSlug)) {
                found = entry.hasNonNull("logoUrl");
            }
        }
        assertThat(found).isTrue();
        brand = read(admin.perform(delete("/api/v1/admin/brands/" + brandId + "/logo")).andExpect(status().isOk()));
        assertThat(brand.hasNonNull("logo")).isFalse();
        assertThat(audits("brand.logo", brandId)).isEqualTo(1);
        assertThat(audits("brand.logo-remove", brandId)).isEqualTo(1);
    }

    @Test
    void savingStockThatWasSoldMeanwhileIsRefusedInsteadOfBringingPairsBack() throws Exception {
        long product = fx.product(unique("st"), "Stock Runner", brandId, "MEN", categoryId, "x");
        long colour = fx.colourway(product, "Cloud", "white", "120.00", null, 0);
        fx.sizes(colour, 0, 3, 5);
        List<Long> sizes = jdbc.sql("SELECT id FROM product_variant WHERE colourway_id = :c ORDER BY size_sort")
                .param("c", colour).query(Long.class).list();
        long sold = sizes.get(1);
        long other = sizes.get(2);
        // The editor is open with 3 and 5 on screen; then one pair of the first is sold.
        String order = unique("sale");
        stock.reserve(sold, 1, order);
        stock.consume(order);
        String body = "{\"locationId\":" + location() + ",\"quantities\":[{\"variantId\":" + other + ",\"onHand\":9,\"seenOnHand\":5},"
                + "{\"variantId\":" + sold + ",\"onHand\":4,\"seenOnHand\":3}]}";
        send(put("/api/v1/admin/colourways/" + colour + "/stock"), body).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STALE_VERSION"));
        String onHand = "SELECT on_hand FROM inventory WHERE variant_id = :v";
        assertThat(jdbc.sql(onHand).param("v", sold).query(Integer.class).single()).isEqualTo(2);
        assertThat(jdbc.sql(onHand).param("v", other).query(Integer.class).single()).as("all or nothing").isEqualTo(5);

        // With the number that is there now, it saves, and the history has the difference.
        send(put("/api/v1/admin/colourways/" + colour + "/stock"), body.replace("\"seenOnHand\":3", "\"seenOnHand\":2"))
                .andExpect(status().isOk());
        assertThat(jdbc.sql(onHand).param("v", sold).query(Integer.class).single()).isEqualTo(4);
        assertThat(jdbc.sql("SELECT on_hand_change FROM stock_movement WHERE variant_id = :v AND reason = 'ADJUSTMENT'")
                .param("v", sold).query(Integer.class).single()).isEqualTo(2);
        // An old page that does not say what it saw cannot save.
        send(put("/api/v1/admin/colourways/" + colour + "/stock"), "{\"locationId\":" + location()
                + ",\"quantities\":[{\"variantId\":" + sold + ",\"onHand\":7}]}").andExpect(status().isBadRequest());
    }

    private JsonNode importCsv(String text, boolean apply) throws Exception {
        return read(admin.perform(multipart("/api/v1/admin/products/import")
                .file(new MockMultipartFile("file", "p.csv", "text/csv", text.getBytes(StandardCharsets.UTF_8)))
                .param("apply", String.valueOf(apply))).andExpect(status().isOk()));
    }

    @Test
    void aCsvWithoutTheOptionalColumnsLeavesSalesBarcodesWidthsAndWeightsAlone() throws Exception {
        String style = unique("KEEP").toUpperCase();
        String slug = unique("keep-shoe");
        String barcode = String.valueOf(100000000000L + java.util.concurrent.ThreadLocalRandom.current().nextLong(800000000000L));
        importCsv("product_slug,product_name,brand_slug,gender,tax_category,style_code,colour_name,filter_colour,regular_price,sale_price,"
                + "sale_starts_at,sale_ends_at,sku,size_system,size,width,barcode,weight_grams\n"
                + slug + ",Keep Shoe," + brandSlug + ",MEN,FOOTWEAR_ADULT," + style + ",Black,black,100,80,2026-01-01T00:00:00Z,2036-01-01T00:00:00Z,"
                + style + "-9,US_M,9,WIDE," + barcode + ",700\n", true);
        String before = jdbc.sql("""
                        SELECT concat_ws('|', c.sale_price, c.sale_starts_at, c.sale_ends_at, v.barcode, v.weight_grams, v.width)
                        FROM product_variant v JOIN colourway c ON c.id = v.colourway_id WHERE v.sku = :s""")
                .param("s", style + "-9").query(String.class).single();
        assertThat(before).contains("80.00").contains(barcode).contains("700").contains("WIDE");

        String required = "product_slug,product_name,brand_slug,gender,tax_category,style_code,colour_name,filter_colour,regular_price,sku,size_system,size\n"
                + slug + ",Keep Shoe," + brandSlug + ",MEN,FOOTWEAR_ADULT," + style + ",Jet black,black,%s," + style + "-9,US_M,9\n";
        JsonNode result = importCsv(required.formatted("110"), true);
        assertThat(result.get("errors")).isEmpty();
        assertThat(result.get("applied").asBoolean()).isTrue();
        assertThat(jdbc.sql("""
                        SELECT concat_ws('|', c.sale_price, c.sale_starts_at, c.sale_ends_at, v.barcode, v.weight_grams, v.width)
                        FROM product_variant v JOIN colourway c ON c.id = v.colourway_id WHERE v.sku = :s""")
                .param("s", style + "-9").query(String.class).single()).isEqualTo(before);
        assertThat(jdbc.sql("SELECT name || regular_price FROM colourway WHERE style_code = :s").param("s", style)
                .query(String.class).single()).isEqualTo("Jet black110.00");
        // A regular price at or below the sale that stays is refused in the preview.
        assertThat(importCsv(required.formatted("80"), false).at("/errors/0/column").asString()).isEqualTo("regular_price");
    }

    @Test
    void theCsvPreviewFindsTheSameSizeTwice() throws Exception {
        String style = unique("DUP").toUpperCase();
        String slug = unique("dup-shoe");
        String header = "product_slug,product_name,brand_slug,gender,tax_category,style_code,colour_name,filter_colour,regular_price,sku,size_system,size\n";
        String row = slug + ",Dup Shoe," + brandSlug + ",MEN,FOOTWEAR_ADULT," + style + ",Black,black,100," + style + "-%s,US_M,9\n";
        JsonNode inFile = importCsv(header + row.formatted("A") + row.formatted("B"), false);
        assertThat(inFile.at("/errors/0/line").asInt()).isEqualTo(3);
        assertThat(inFile.at("/errors/0/column").asString()).isEqualTo("size");
        assertThat(importCsv(header + row.formatted("A"), true).get("applied").asBoolean()).isTrue();
        assertThat(importCsv(header + row.formatted("B"), false).at("/errors/0/column").asString()).isEqualTo("size");
    }

    @Test
    void aComingSoonProductKeepsItsReleaseDate() throws Exception {
        JsonNode p = readyDraft("Soon Racer");
        long id = p.get("id").asLong();
        jdbc.sql("UPDATE product SET release_at = now() + interval '10 days' WHERE id = :id").param("id", id).update();
        p = read(send(post("/api/v1/admin/products/" + id + "/status"), "{\"status\":\"COMING_SOON\",\"version\":" + p.get("version") + "}")
                .andExpect(status().isOk()));
        send(put("/api/v1/admin/products/" + id), productJson("Soon Racer", p.get("version").asLong()))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.errors[*].code", hasItem("release")));
        assertThat(jdbc.sql("SELECT release_at IS NOT NULL FROM product WHERE id = :id").param("id", id).query(Boolean.class).single()).isTrue();
    }
}
