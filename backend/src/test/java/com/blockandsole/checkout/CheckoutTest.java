package com.blockandsole.checkout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.catalog.CatalogueFixtures;
import com.blockandsole.order.OrderService;
import com.blockandsole.payment.FakePaymentProvider;
import com.blockandsole.payment.PaymentProvider;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.Color;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Checkout end to end against PostgreSQL, with the test-only payment provider. */
@IntegrationTest
@Import(CatalogueFixtures.class)
class CheckoutTest {

    static final String ONTARIO = """
            {"email":"guest@example.com","firstName":"Sam","lastName":"Lee","delivery":"STANDARD",
             "address":{"line1":"1 King St W","city":"Toronto","province":"ON","postalCode":"m5h1a1"}}""";

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired CatalogueFixtures fx;
    @Autowired ObjectMapper json;
    @Autowired FakePaymentProvider provider;
    @Autowired OrderService orders;

    long brand;
    long category;

    @BeforeEach
    void setUp() {
        provider.reset();
        String slug = CatalogueFixtures.unique("brand");
        brand = fx.brand(slug, "Brand " + slug);
        fx.category("men", "Men");
        category = fx.category("men/" + CatalogueFixtures.unique("cat"), "Checkout test");
    }

    /** A published shoe with {@code stock} pairs in size 11; returns that SKU. */
    private String shoe(String price, int stock) {
        long product = fx.product(CatalogueFixtures.unique("co"), "Checkout Runner", brand, "MEN", category, "x");
        long colour = fx.colourway(product, "Cloud", "white", price, null, 0);
        fx.sizes(colour, 0, 0, stock);
        fx.primaryImage(colour, Color.WHITE);
        fx.publish(product);
        return jdbc.sql("SELECT sku FROM product_variant WHERE colourway_id = :c ORDER BY size_sort DESC LIMIT 1")
                .param("c", colour).query(String.class).single();
    }

    private Browser guestWith(String sku) throws Exception {
        Browser guest = new Browser(mvc);
        guest.perform(post("/api/v1/cart/items").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"%s\",\"quantity\":1}".formatted(sku))).andExpect(status().isOk());
        return guest;
    }

    private ResultActions start(Browser b, String key, String body) throws Exception {
        var request = post("/api/v1/checkout").contentType(MediaType.APPLICATION_JSON).content(body);
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return b.perform(request);
    }

    private JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private ResultActions webhook(String eventId, String type, String ref, String signature) throws Exception {
        return mvc.perform(post("/api/v1/payments/stripe/webhook").contentType(MediaType.APPLICATION_JSON)
                .header("Stripe-Signature", signature).content(FakePaymentProvider.event(eventId, type, ref)));
    }

    private String one(String sql, String number) {
        return jdbc.sql(sql).param("n", number).query(String.class).single();
    }

    private int onHand(String sku) {
        return jdbc.sql("SELECT SUM(i.on_hand) FROM inventory i JOIN product_variant v ON v.id = i.variant_id WHERE v.sku = :s")
                .param("s", sku).query(Integer.class).single();
    }

    private int reserved(String sku) {
        return jdbc.sql("SELECT SUM(i.reserved) FROM inventory i JOIN product_variant v ON v.id = i.variant_id WHERE v.sku = :s")
                .param("s", sku).query(Integer.class).single();
    }

    @Test
    void aDoubleClickedCheckoutCreatesOneOrderAndOnePaymentWithTheSpecTotals() throws Exception {
        String sku = shoe("129.99", 5);
        Browser guest = guestWith(sku);
        String code = CatalogueFixtures.unique("T").toUpperCase().replace("-", "");
        jdbc.sql("INSERT INTO coupon (code, description, type, value) VALUES (:c, 'Ten', 'PERCENT', 10)").param("c", code).update();
        guest.perform(put("/api/v1/cart/coupon").contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + code + "\"}"))
                .andExpect(status().isOk());

        guest.perform(post("/api/v1/checkout/quote").contentType(MediaType.APPLICATION_JSON).content(ONTARIO))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(132.20))
                .andExpect(jsonPath("$.taxes[0].amount").value(15.21));

        String key = UUID.randomUUID().toString();
        JsonNode first = body(start(guest, key, ONTARIO).andExpect(status().isOk()));
        JsonNode second = body(start(guest, key, ONTARIO).andExpect(status().isOk()));
        String number = first.get("orderNumber").asText();
        assertThat(second.get("orderNumber").asText()).isEqualTo(number);
        assertThat(first.get("clientSecret").asText()).isEqualTo("pi_" + number + "_secret");
        assertThat(first.get("total").decimalValue()).isEqualByComparingTo("132.20");
        assertThat(provider.starts.get()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM customer_order WHERE email = 'guest@example.com' AND order_number = :n")
                .param("n", number).query(Integer.class).single()).isEqualTo(1);
        assertThat(one("SELECT status || '/' || payment_status FROM customer_order WHERE order_number = :n", number))
                .isEqualTo("AWAITING_PAYMENT/PENDING");
        assertThat(one("SELECT ship_postal_code FROM customer_order WHERE order_number = :n", number)).isEqualTo("M5H 1A1");
        assertThat(one("SELECT amount::TEXT FROM order_tax t JOIN customer_order o ON o.id = t.order_id WHERE o.order_number = :n", number))
                .isEqualTo("15.21");
        assertThat(reserved(sku)).isEqualTo(1);
        assertThat(jdbc.sql("SELECT times_used FROM coupon WHERE code = :c").param("c", code).query(Integer.class).single())
                .isEqualTo(1);
    }

    @Test
    void onlyAVerifiedWebhookConfirmsAndDuplicatesAreHarmless() throws Exception {
        String sku = shoe("80.00", 5);
        Browser guest = guestWith(sku);
        String number = body(start(guest, UUID.randomUUID().toString(), ONTARIO).andExpect(status().isOk()))
                .get("orderNumber").asText();
        String ref = "pi_" + number;

        webhook("evt_forged_" + number, "payment_intent.succeeded", ref, "nope").andExpect(status().isBadRequest());
        assertThat(one("SELECT payment_status FROM customer_order WHERE order_number = :n", number)).isEqualTo("PENDING");
        // The success page alone never marks it paid: the provider still says "open".
        guest.perform(post("/api/v1/checkout/" + number + "/confirm")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentStatus").value("PENDING"));

        webhook("evt_ok_" + number, "payment_intent.succeeded", ref, FakePaymentProvider.SIGNATURE).andExpect(status().isOk());
        webhook("evt_ok_" + number, "payment_intent.succeeded", ref, FakePaymentProvider.SIGNATURE).andExpect(status().isOk());
        webhook("evt_again_" + number, "payment_intent.succeeded", ref, FakePaymentProvider.SIGNATURE).andExpect(status().isOk());

        assertThat(one("SELECT status || '/' || payment_status FROM customer_order WHERE order_number = :n", number))
                .isEqualTo("CONFIRMED/PAID");
        assertThat(onHand(sku)).isEqualTo(4);
        assertThat(reserved(sku)).isZero();
        assertThat(jdbc.sql("""
                        SELECT count(*) FROM order_status_history h JOIN customer_order o ON o.id = h.order_id
                        WHERE o.order_number = :n AND h.to_status IN ('PAID', 'CONFIRMED')
                        """).param("n", number).query(Integer.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_message WHERE subject = :s")
                .param("s", "Order " + number + " confirmed").query(Integer.class).single()).isEqualTo(1);
        guest.perform(get("/api/v1/cart")).andExpect(jsonPath("$.itemCount").value(0));
        guest.perform(post("/api/v1/checkout/" + number + "/confirm")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.items[0].sku").value(sku));
        // Another visitor cannot see it.
        new Browser(mvc).perform(post("/api/v1/checkout/" + number + "/confirm")).andExpect(status().isNotFound());
    }

    @Test
    void theServerSideCheckConfirmsWhenTheProviderSaysPaid() throws Exception {
        Browser guest = guestWith(shoe("80.00", 5));
        String number = body(start(guest, UUID.randomUUID().toString(), ONTARIO)).get("orderNumber").asText();
        provider.states.put("pi_" + number, new PaymentProvider.Status("SUCCEEDED", new BigDecimal("101.69")));
        guest.perform(post("/api/v1/checkout/" + number + "/confirm")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.paymentStatus").value("PAID"))
                .andExpect(jsonPath("$.total").value(101.69)); // 80 + 9.99 + HST 13% (11.70)
    }

    @Test
    void anUnpaidOrderExpiresAndALatePaymentHoldsTheStockAgain() throws Exception {
        String sku = shoe("80.00", 5);
        Browser guest = guestWith(sku);
        String number = body(start(guest, UUID.randomUUID().toString(), ONTARIO)).get("orderNumber").asText();
        jdbc.sql("UPDATE customer_order SET expires_at = now() - INTERVAL '1 minute' WHERE order_number = :n")
                .param("n", number).update();
        orders.expireDue();
        assertThat(one("SELECT status FROM customer_order WHERE order_number = :n", number)).isEqualTo("EXPIRED");
        assertThat(reserved(sku)).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_message WHERE kind = 'PAYMENT_CANCEL' AND subject = :n")
                .param("n", number).query(Integer.class).single()).isEqualTo(1);

        webhook("evt_late_" + number, "payment_intent.succeeded", "pi_" + number, FakePaymentProvider.SIGNATURE)
                .andExpect(status().isOk());
        assertThat(one("SELECT status || '/' || payment_status FROM customer_order WHERE order_number = :n", number))
                .isEqualTo("CONFIRMED/PAID");
        assertThat(onHand(sku)).isEqualTo(4);
    }

    @Test
    void aLatePaymentForStockThatIsGoneIsRefundedAutomatically() throws Exception {
        String sku = shoe("80.00", 1);
        Browser guest = guestWith(sku);
        String number = body(start(guest, UUID.randomUUID().toString(), ONTARIO)).get("orderNumber").asText();
        jdbc.sql("UPDATE customer_order SET expires_at = now() - INTERVAL '1 minute' WHERE order_number = :n")
                .param("n", number).update();
        orders.expireDue();
        // Someone else bought the last pair meanwhile.
        jdbc.sql("UPDATE inventory SET on_hand = 0 WHERE variant_id = (SELECT id FROM product_variant WHERE sku = :s)")
                .param("s", sku).update();

        webhook("evt_gone_" + number, "payment_intent.succeeded", "pi_" + number, FakePaymentProvider.SIGNATURE)
                .andExpect(status().isOk());
        assertThat(one("SELECT status || '/' || payment_status FROM customer_order WHERE order_number = :n", number))
                .isEqualTo("CANCELLED/REFUNDED");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_message WHERE kind = 'PAYMENT_REFUND' AND recipient = :r")
                .param("r", "pi_" + number).query(Integer.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_message WHERE subject = :s")
                .param("s", "Your order " + number + " was refunded").query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void checkoutChecksItsInput() throws Exception {
        Browser guest = guestWith(shoe("80.00", 5));
        start(guest, null, ONTARIO).andExpect(status().isBadRequest());
        start(guest, UUID.randomUUID().toString(), ONTARIO.replace("m5h1a1", "V6B 1A1")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("address.postalCode"));
        start(guest, UUID.randomUUID().toString(), ONTARIO.replace("\"STANDARD\"", "\"PICKUP\""))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("storeId"));
        start(new Browser(mvc), UUID.randomUUID().toString(), ONTARIO).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CHECKOUT_CHANGED"));
        provider.configured = false;
        start(guest, UUID.randomUUID().toString(), ONTARIO).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PAYMENTS_UNAVAILABLE"));
        guest.perform(get("/api/v1/checkout/options")).andExpect(jsonPath("$.paymentsAvailable").value(false));
    }
}
