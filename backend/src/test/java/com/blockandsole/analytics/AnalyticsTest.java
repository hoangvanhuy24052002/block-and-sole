package com.blockandsole.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.auth.AuthTestSupport;
import com.blockandsole.catalog.CatalogueFixtures;
import com.blockandsole.order.OrderTestSupport;
import com.blockandsole.payment.FakePaymentProvider;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Dashboard and reports (Phase 10b). The test database is shared with other tests, so each check compares the
 * figures before and after this test's own orders.
 */
@IntegrationTest
@Import(CatalogueFixtures.class)
class AnalyticsTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    @Autowired CatalogueFixtures fx;
    @Autowired FakePaymentProvider provider;

    Browser admin;
    String today;

    @BeforeEach
    void setUp() throws Exception {
        provider.reset();
        admin = new Browser(mvc);
        AuthTestSupport.signInStaff(admin, jdbc, AuthTestSupport.newEmail(), "ADMIN");
        today = LocalDate.now(ZoneId.of("America/Toronto")).toString();
    }

    private JsonNode dashboard() throws Exception {
        return json.readTree(admin.perform(get("/api/v1/admin/dashboard").param("from", today).param("to", today))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private static BigDecimal kpi(JsonNode d, String row, String key) {
        for (JsonNode k : d.get(row)) {
            if (k.get("key").asString().equals(key)) {
                return k.get("value").decimalValue();
            }
        }
        throw new AssertionError("No KPI " + key);
    }

    private JsonNode report(String key) throws Exception {
        return json.readTree(admin.perform(get("/api/v1/admin/analytics/" + key).param("from", today).param("to", today))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    @Test
    void theDashboardCountsPaidOrdersRefundsAndNewCustomers() throws Exception {
        JsonNode before = dashboard();
        OrderTestSupport.Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "100.00", 5);
        String buyer = "dash-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        Browser guest = new Browser(mvc);
        String first = OrderTestSupport.buy(mvc, guest, json, shoe.sku(), buyer);
        OrderTestSupport.buy(mvc, guest, json, shoe.sku(), buyer);
        JsonNode after = dashboard();
        // Two $100 orders (free delivery, 13% HST each = $113.00) by one new buyer.
        assertThat(kpi(after, "sales", "netSales").subtract(kpi(before, "sales", "netSales"))).isEqualByComparingTo("200.00");
        assertThat(kpi(after, "sales", "orders").subtract(kpi(before, "sales", "orders"))).isEqualByComparingTo("2");
        assertThat(kpi(after, "sales", "units").subtract(kpi(before, "sales", "units"))).isEqualByComparingTo("2");
        assertThat(kpi(after, "sales", "newCustomers").subtract(kpi(before, "sales", "newCustomers"))).isEqualByComparingTo("1");
        assertThat(kpi(after, "work", "toFulfil").subtract(kpi(before, "work", "toFulfil"))).isEqualByComparingTo("2");
        assertThat(after.get("work").get(0).has("previous")).isFalse();
        assertThat(after.get("range").get("previousTo").asString()).isEqualTo(LocalDate.parse(today).minusDays(1).toString());
        assertThat(after.get("chart").get("bucket").asString()).isEqualTo("DAY");
        assertThat(after.get("chart").get("points")).hasSize(1);
        assertThat(after.get("topProducts").toString()).contains("Order Runner");

        // Refund $56.50 of $113.00: half the merchandise ($50.00) comes off net sales.
        admin.perform(post("/api/v1/admin/orders/" + first + "/refunds").contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":56.50,\"refundedSoFar\":0,\"reason\":\"GOODWILL\"}")).andExpect(status().isCreated());
        JsonNode refunded = dashboard();
        assertThat(kpi(after, "sales", "netSales").subtract(kpi(refunded, "sales", "netSales"))).isEqualByComparingTo("50.00");
        assertThat(report("refunds").get("totals").get("amount").decimalValue()).isGreaterThanOrEqualTo(new BigDecimal("56.50"));
        assertThat(refunded.get("work").toString()).contains("returnsOpen");
        assertThat(kpi(refunded, "sales", "orders")).isEqualByComparingTo(kpi(after, "sales", "orders"));

        JsonNode sales = report("sales");
        assertThat(sales.get("rows")).hasSize(1);
        JsonNode row = sales.get("rows").get(0);
        assertThat(row.get("period").asString()).isEqualTo(today);
        assertThat(row.get("net").decimalValue()).isEqualByComparingTo(
                row.get("gross").decimalValue().subtract(row.get("discounts").decimalValue()).subtract(row.get("refunds").decimalValue()));
        assertThat(report("refunds").toString()).contains("Goodwill");
        assertThat(report("customers").get("rows").toString()).contains("New");
        assertThat(report("sizes").get("totals").get("units").asLong()).isGreaterThanOrEqualTo(2);
        assertThat(report("inventory").get("columns").toString()).contains("Turnover");
        assertThat(report("gift-cards").get("rows")).hasSize(5);
        assertThat(report("returns").get("notes").toString()).contains("Return rate");
    }

    @Test
    void csvExportsGuardAgainstSpreadsheetFormulas() throws Exception {
        String slug = CatalogueFixtures.unique("brand");
        long brand = fx.brand(slug, "Brand " + slug);
        fx.category("men", "Men");
        long category = fx.category("men/" + CatalogueFixtures.unique("cat"), "CSV test");
        long product = fx.product(CatalogueFixtures.unique("csv"), "=HYPERLINK(\"http://x\")", brand, "MEN", category, "x");
        long colour = fx.colourway(product, "Cloud", "white", "40.00", null, 0);
        fx.sizes(colour, 0, 0, 2);
        fx.primaryImage(colour, Color.WHITE);
        fx.publish(product);
        String sku = jdbc.sql("SELECT sku FROM product_variant WHERE colourway_id = :c ORDER BY size_sort DESC LIMIT 1")
                .param("c", colour).query(String.class).single();
        OrderTestSupport.buy(mvc, new Browser(mvc), json, sku, "csv-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com");

        String csv = admin.perform(get("/api/v1/admin/analytics/products.csv").param("from", today).param("to", today))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("products-" + today + "-to-" + today + ".csv")))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(csv).startsWith("﻿Product,Brand,Units,Item sales,Share of item sales\r\n");
        assertThat(csv).contains("\"'=HYPERLINK(\"\"http://x\"\")\"").doesNotContain(",=HYPERLINK");
        assertThat(csv).contains("\r\nTotal,");
    }

    @Test
    void rangesAreCheckedAndOnlyAnalyticsStaffSeeThem() throws Exception {
        admin.perform(get("/api/v1/admin/dashboard").param("from", "2026-12-10").param("to", "2026-12-01"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("from"));
        admin.perform(get("/api/v1/admin/dashboard").param("from", "2020-01-01").param("to", "2026-12-01"))
                .andExpect(status().isBadRequest());
        admin.perform(get("/api/v1/admin/analytics/sales").param("from", "2026-01-01").param("to", "2026-12-31").param("groupBy", "month"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rows.length()").value(12))
                .andExpect(jsonPath("$.rows[0].period").value("2026-01-01"));
        admin.perform(get("/api/v1/admin/dashboard").param("from", "2026-01-01").param("to", "2026-12-31"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.chart.bucket").value("MONTH"))
                .andExpect(jsonPath("$.chart.points.length()").value(12));
        admin.perform(get("/api/v1/admin/analytics/nope")).andExpect(status().isNotFound());
        admin.perform(get("/api/v1/admin/analytics")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(12)); // Phase 15 added "campaigns"

        Browser orderManager = new Browser(mvc);
        AuthTestSupport.signInStaff(orderManager, jdbc, AuthTestSupport.newEmail(), "ORDER_MANAGER");
        orderManager.perform(get("/api/v1/admin/dashboard")).andExpect(status().isForbidden());
        orderManager.perform(get("/api/v1/admin/analytics/sales.csv")).andExpect(status().isForbidden());
    }

    /** I22: points used on an order are not the code's discount. */
    @Test
    void theDiscountReportKeepsPointsApartFromCodes() throws Exception {
        String code = "PTS" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        OrderTestSupport.Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "100.00", 5);
        String order = OrderTestSupport.buy(mvc, new Browser(mvc), json, shoe.sku(),
                "pts-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com");
        BigDecimal before = rewardsRow(report("discounts"));
        // A $100 order with $10 off from the code and $25 off from 2,500 points.
        jdbc.sql("UPDATE customer_order SET coupon_code = :c, discount = 35, reward_points = 2500, reward_discount = 25, total = total - 35 WHERE order_number = :n")
                .param("c", code).param("n", order).update();

        JsonNode report = report("discounts");
        BigDecimal given = null;
        for (JsonNode row : report.get("rows")) {
            if (row.get("name").asString().equals(code)) {
                given = row.get("discount").decimalValue();
            }
        }
        assertThat(given).isEqualByComparingTo("10.00");
        assertThat(rewardsRow(report).subtract(before)).isEqualByComparingTo("25.00");
    }

    private static BigDecimal rewardsRow(JsonNode report) {
        for (JsonNode row : report.get("rows")) {
            if (row.get("type").asString().equals("Rewards")) {
                return row.get("discount").decimalValue();
            }
        }
        return BigDecimal.ZERO;
    }
}
