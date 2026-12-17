package com.blockandsole.pricing;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.auth.AuthTestSupport;
import com.blockandsole.catalog.CatalogueFixtures;
import com.blockandsole.order.OrderTestSupport;
import com.blockandsole.order.OrderTestSupport.Shoe;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Coupon and promotion admin (Phase 10a) and automatic promotions in the bag, checkout and order. */
@IntegrationTest
@Import(CatalogueFixtures.class)
class OfferAdminTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    @Autowired CatalogueFixtures fx;

    Browser admin;
    final List<Long> promotions = new ArrayList<>();

    @BeforeEach
    void signIn() throws Exception {
        admin = new Browser(mvc);
        AuthTestSupport.signInStaff(admin, jdbc, newEmail(), "ADMIN");
    }

    /** Promotions are store-wide: pause every one this test made so no other test sees it. */
    @AfterEach
    void pausePromotions() {
        if (!promotions.isEmpty()) {
            jdbc.sql("UPDATE promotion SET active = FALSE WHERE id IN (:ids)").param("ids", promotions).update();
        }
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String body) throws Exception {
        return admin.perform(request.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode read(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private static String couponJson(String code, String type, String value, String extra, Long version) {
        return """
                {"code":"%s","description":"Test coupon","type":"%s","value":%s,"minSpend":0,"firstOrderOnly":false,
                 "membersOnly":false,"includeReleases":false,"stackable":false,"active":true,"targets":[]%s,"version":%s}"""
                .formatted(code, type, value, extra, version);
    }

    private static String promotionJson(String name, String type, String value, long productId, boolean membersOnly,
                                        Long version) {
        return """
                {"name":"%s","type":"%s","value":%s,"minSpend":0,"membersOnly":%s,"includeReleases":false,"active":true,
                 "targets":[{"type":"PRODUCT","id":%d,"excluded":false}],"version":%s}"""
                .formatted(name, type, value, membersOnly, productId, version);
    }

    private long promotion(String name, String value, long productId, boolean membersOnly) throws Exception {
        long id = read(send(post("/api/v1/admin/promotions"), promotionJson(name, "PERCENT", value, productId, membersOnly, null))
                .andExpect(status().isCreated())).get("id").asLong();
        promotions.add(id);
        return id;
    }

    private static String code() {
        return CatalogueFixtures.unique("T").toUpperCase().replaceAll("[^A-Z0-9]", "");
    }

    @Test
    void onlyStaffWhoManagePricingSeeOffers() throws Exception {
        mvc.perform(get("/api/v1/admin/coupons")).andExpect(status().isUnauthorized());
        Browser customer = new Browser(mvc);
        AuthTestSupport.signUp(customer, jdbc, newEmail());
        customer.perform(get("/api/v1/admin/coupons")).andExpect(status().isForbidden());
        Browser orders = new Browser(mvc);
        AuthTestSupport.signInStaff(orders, jdbc, newEmail(), "ORDER_MANAGER");
        orders.perform(get("/api/v1/admin/promotions")).andExpect(status().isForbidden());
        admin.perform(get("/api/v1/admin/coupons")).andExpect(status().isOk());
    }

    @Test
    void couponLifecycleIsCheckedVersionedAndAudited() throws Exception {
        String code = code();
        JsonNode created = read(send(post("/api/v1/admin/coupons"), couponJson(code.toLowerCase(), "PERCENT", "15", "", null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.status").value("LIVE"))
                .andExpect(jsonPath("$.deletable").value(true)));
        long id = created.get("id").asLong();
        long version = created.get("version").asLong();
        assertThat(audit("coupon.create", id)).isEqualTo(1);

        // Same code again, a percentage over 100, buy X get Y without quantities, an end before the start.
        send(post("/api/v1/admin/coupons"), couponJson(code, "PERCENT", "10", "", null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("code"));
        send(post("/api/v1/admin/coupons"), couponJson(code(), "PERCENT", "150", "", null))
                .andExpect(status().isBadRequest());
        send(post("/api/v1/admin/coupons"), couponJson(code(), "BUY_X_GET_Y", "100", "", null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("buyQuantity"));
        send(post("/api/v1/admin/coupons"), couponJson(code(), "FIXED", "5",
                ",\"startsAt\":\"2030-01-02T00:00:00Z\",\"endsAt\":\"2030-01-01T00:00:00Z\"", null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("endsAt"));

        // Scheduled for later, then a stale save is refused.
        send(put("/api/v1/admin/coupons/" + id), couponJson(code, "PERCENT", "15", ",\"startsAt\":\"2099-01-01T00:00:00Z\"", version))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SCHEDULED"));
        send(put("/api/v1/admin/coupons/" + id), couponJson(code, "PERCENT", "20", "", version))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
        assertThat(audit("coupon.update", id)).isEqualTo(1);
        admin.perform(get("/api/v1/admin/coupons").param("status", "SCHEDULED").param("q", code))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].code").value(code));

        admin.perform(delete("/api/v1/admin/coupons/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":" + (version + 1) + "}")).andExpect(status().isNoContent());
        assertThat(audit("coupon.delete", id)).isEqualTo(1);
    }

    @Test
    void aUsedCouponCanBePausedButNotDeleted() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "120.00", 3);
        String code = code();
        long id = read(send(post("/api/v1/admin/coupons"), couponJson(code, "FIXED", "10", "", null))
                .andExpect(status().isCreated())).get("id").asLong();
        Browser guest = new Browser(mvc);
        guest.perform(post("/api/v1/cart/items").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"%s\",\"quantity\":1}".formatted(shoe.sku()))).andExpect(status().isOk());
        guest.perform(put("/api/v1/cart/coupon").contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"%s\"}".formatted(code))).andExpect(status().isOk());
        String number = OrderTestSupport.buy(mvc, guest, json, shoe.sku(), newEmail());
        assertThat(jdbc.sql("SELECT coupon_code FROM customer_order WHERE order_number = :n").param("n", number)
                .query(String.class).single()).isEqualTo(code);

        JsonNode coupon = read(admin.perform(get("/api/v1/admin/coupons/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.paidUses").value(1)).andExpect(jsonPath("$.deletable").value(false)));
        long version = coupon.get("version").asLong();
        admin.perform(delete("/api/v1/admin/coupons/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":" + version + "}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IN_USE"));
        // The total limit cannot go below the uses already counted.
        send(put("/api/v1/admin/coupons/" + id), couponJson(code, "FIXED", "10", ",\"totalLimit\":1", version))
                .andExpect(status().isOk());
        send(put("/api/v1/admin/coupons/" + id), couponJson(code, "FIXED", "10", ",\"totalLimit\":1", version + 1)
                .replace("\"active\":true", "\"active\":false"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAUSED"));
    }

    @Test
    void aPromotionIsAppliedInTheBagAndKeptOnTheOrder() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "100.00", 3);
        long id = promotion("Launch week 20% off", "20", shoe.productId(), false);
        assertThat(audit("promotion.create", id)).isEqualTo(1);

        Browser guest = new Browser(mvc);
        guest.perform(post("/api/v1/cart/items").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"%s\",\"quantity\":1}".formatted(shoe.sku())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.promotion.name").value("Launch week 20% off"))
                .andExpect(jsonPath("$.promotion.discount").value(20.00))
                .andExpect(jsonPath("$.discount").value(20.00));

        // A code that cannot be combined and saves less is refused with the reason.
        String code = code();
        send(post("/api/v1/admin/coupons"), couponJson(code, "PERCENT", "10", "", null)).andExpect(status().isCreated());
        guest.perform(put("/api/v1/cart/coupon").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"%s\"}".formatted(code)))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("COUPON_REJECTED"));

        // Remove the line again; buy() adds it once more.
        String bag = guest.perform(get("/api/v1/cart")).andReturn().getResponse().getContentAsString();
        long line = json.readTree(bag).get("items").get(0).get("id").asLong();
        guest.perform(delete("/api/v1/cart/items/" + line)).andExpect(status().isOk());
        String number = OrderTestSupport.buy(mvc, guest, json, shoe.sku(), newEmail());
        var order = jdbc.sql("SELECT promotion_id, promotion_name, promotion_discount, discount FROM customer_order WHERE order_number = :n")
                .param("n", number).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getBigDecimal(3),
                        rs.getBigDecimal(4)}).single();
        assertThat(order[0]).isEqualTo(id);
        assertThat(order[1]).isEqualTo("Launch week 20% off");
        assertThat((BigDecimal) order[2]).isEqualByComparingTo("20.00");
        assertThat((BigDecimal) order[3]).isEqualByComparingTo("20.00");

        // Used by a paid order: shows in the counts and can no longer be deleted.
        JsonNode view = read(admin.perform(get("/api/v1/admin/promotions/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.paidUses").value(1)).andExpect(jsonPath("$.discountGiven").value(20.00)));
        admin.perform(delete("/api/v1/admin/promotions/" + id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":" + view.get("version").asLong() + "}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IN_USE"));
    }

    @Test
    void membersOnlyPromotionsNeedASignedInCustomer() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "80.00", 5);
        promotion("Members 25", "25", shoe.productId(), true);
        String line = "{\"sku\":\"%s\",\"quantity\":1}".formatted(shoe.sku());

        Browser guest = new Browser(mvc);
        guest.perform(post("/api/v1/cart/items").contentType(MediaType.APPLICATION_JSON).content(line))
                .andExpect(status().isOk()).andExpect(jsonPath("$.promotion").doesNotExist());
        Browser member = new Browser(mvc);
        AuthTestSupport.signUp(member, jdbc, newEmail());
        member.perform(post("/api/v1/cart/items").contentType(MediaType.APPLICATION_JSON).content(line))
                .andExpect(status().isOk()).andExpect(jsonPath("$.promotion.name").value("Members 25"))
                .andExpect(jsonPath("$.discount").value(20.00));
    }

    @Test
    void pausedAndScheduledPromotionsDoNotApply() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "90.00", 5);
        long id = promotion("Later", "30", shoe.productId(), false);
        long version = read(admin.perform(get("/api/v1/admin/promotions/" + id))).get("version").asLong();
        send(put("/api/v1/admin/promotions/" + id), promotionJson("Later", "PERCENT", "30", shoe.productId(), false, version)
                .replace("\"active\":true", "\"active\":true,\"startsAt\":\"2099-01-01T00:00:00Z\""))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SCHEDULED"));
        Browser guest = new Browser(mvc);
        guest.perform(post("/api/v1/cart/items").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"%s\",\"quantity\":1}".formatted(shoe.sku())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.promotion").doesNotExist())
                .andExpect(jsonPath("$.discount").value(0.00));
        admin.perform(get("/api/v1/admin/offer-targets").param("type", "PRODUCT").param("q", "Order Runner"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].type").value("PRODUCT"));
    }

    private long audit(String action, long id) {
        return jdbc.sql("SELECT count(*) FROM audit_log WHERE action = :a AND entity_id = :e")
                .param("a", action).param("e", String.valueOf(id)).query(Long.class).single();
    }
}
