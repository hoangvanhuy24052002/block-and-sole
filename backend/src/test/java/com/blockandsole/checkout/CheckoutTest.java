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
import com.blockandsole.notification.OutboxSender;
import com.blockandsole.order.OrderService;
import com.blockandsole.payment.FakePaymentProvider;
import com.blockandsole.payment.PaymentProvider;
import java.awt.Color;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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

/** Checkout end to end against PostgreSQL, with the test-only payment provider. */
@IntegrationTest
@Import(CatalogueFixtures.class)
class CheckoutTest {

    static final String ONTARIO = """
            {"email":"guest@example.com","firstName":"Sam","lastName":"Lee","delivery":"STANDARD",
             "address":{"line1":"1 King St W","city":"Toronto","province":"ON","postalCode":"m5h1a1"}}""";

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired org.springframework.transaction.support.TransactionTemplate tx;
    @Autowired CatalogueFixtures fx;
    @Autowired ObjectMapper json;
    @Autowired FakePaymentProvider provider;
    @Autowired OrderService orders;
    @Autowired OutboxSender outbox;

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
    void twoClicksAtTheSameMomentMakeOneOrder() throws Exception {
        String sku = shoe("129.99", 5);
        Browser guest = guestWith(sku);
        String key = UUID.randomUUID().toString();
        CountDownLatch go = new CountDownLatch(1);
        List<Future<JsonNode>> clicks = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            for (int i = 0; i < 4; i++) {
                clicks.add(pool.submit(() -> {
                    go.await();
                    return body(start(guest, key, ONTARIO).andExpect(status().isOk()));
                }));
            }
            go.countDown();
            List<String> numbers = new ArrayList<>();
            for (Future<JsonNode> click : clicks) {
                numbers.add(click.get().get("orderNumber").asString());
            }
            assertThat(numbers).hasSize(4).containsOnly(numbers.getFirst());
        }
        assertThat(reserved(sku)).isEqualTo(1);
    }

    @Test
    void aPaymentOfAnotherAmountThanTheOrderIsNotAccepted() throws Exception {
        String sku = shoe("129.99", 5);
        Browser guest = guestWith(sku);
        String number = body(start(guest, UUID.randomUUID().toString(), ONTARIO).andExpect(status().isOk())).get("orderNumber").asString();
        provider.states.put("pi_" + number, new PaymentProvider.Status("SUCCEEDED", new BigDecimal("1.00")));

        guest.perform(post("/api/v1/checkout/" + number + "/confirm")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentStatus").value("PENDING"));

        assertThat(one("SELECT status || '/' || payment_status FROM customer_order WHERE order_number = :n", number))
                .isEqualTo("AWAITING_PAYMENT/PENDING");
        assertThat(onHand(sku)).isEqualTo(5);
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
        String number = first.get("orderNumber").asString();
        assertThat(second.get("orderNumber").asString()).isEqualTo(number);
        assertThat(first.get("clientSecret").asString()).isEqualTo("pi_" + number + "_secret");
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
                .get("orderNumber").asString();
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
        String number = body(start(guest, UUID.randomUUID().toString(), ONTARIO)).get("orderNumber").asString();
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
        String number = body(start(guest, UUID.randomUUID().toString(), ONTARIO)).get("orderNumber").asString();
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
        String number = body(start(guest, UUID.randomUUID().toString(), ONTARIO)).get("orderNumber").asString();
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

    @Test
    void aWebhookThatFailedHalfwayIsProcessedWhenTheProviderSendsItAgain() throws Exception {
        String sku = shoe("80.00", 5);
        String number = body(start(guestWith(sku), UUID.randomUUID().toString(), ONTARIO)).get("orderNumber").asString();
        String ref = "pi_" + number;

        whileTheDatabaseRefuses("payment", "provider_ref <> '" + ref + "' OR status <> 'SUCCEEDED'", () ->
                assertThat(webhook("evt_retry_" + number, "payment_intent.succeeded", ref, FakePaymentProvider.SIGNATURE)
                        .andReturn().getResponse().getStatus()).as("the provider must be told to try again").isGreaterThanOrEqualTo(400));
        assertThat(state(number)).isEqualTo("AWAITING_PAYMENT/PENDING");

        webhook("evt_retry_" + number, "payment_intent.succeeded", ref, FakePaymentProvider.SIGNATURE).andExpect(status().isOk());
        webhook("evt_retry_" + number, "payment_intent.succeeded", ref, FakePaymentProvider.SIGNATURE).andExpect(status().isOk());
        assertThat(state(number)).isEqualTo("CONFIRMED/PAID");
        assertThat(onHand(sku)).isEqualTo(4);
        assertThat(outboxCount("subject = :v", "Order " + number + " confirmed")).isEqualTo(1);
    }

    @Test
    void aPaymentForACancelledOrderIsRefundedEvenWhenTheFirstRefundTryFails() throws Exception {
        String number = body(start(guestWith(shoe("80.00", 5)), UUID.randomUUID().toString(), ONTARIO)).get("orderNumber").asString();
        String ref = "pi_" + number;
        orders.cancel(orderId(number), null);

        whileTheDatabaseRefuses("customer_order", "order_number <> '" + number + "' OR payment_status <> 'REFUNDED'", () ->
                assertThat(webhook("evt_cancel_" + number, "payment_intent.succeeded", ref, FakePaymentProvider.SIGNATURE)
                        .andReturn().getResponse().getStatus()).isGreaterThanOrEqualTo(400));
        assertThat(state(number)).isEqualTo("CANCELLED/PAID");

        webhook("evt_cancel_" + number, "payment_intent.succeeded", ref, FakePaymentProvider.SIGNATURE).andExpect(status().isOk());
        assertThat(state(number)).isEqualTo("CANCELLED/REFUNDED");
        assertThat(outboxCount("kind = 'PAYMENT_REFUND' AND recipient = :v", ref)).isEqualTo(1);
    }

    @Test
    void cancellingAPaymentThatAlreadySucceededRefundsACancelledOrder() throws Exception {
        String number = body(start(guestWith(shoe("80.00", 5)), UUID.randomUUID().toString(), ONTARIO)).get("orderNumber").asString();
        orders.cancel(orderId(number), null);
        // The customer paid in the same moment and no webhook ever arrived.
        provider.states.put("pi_" + number, new PaymentProvider.Status("SUCCEEDED", new BigDecimal("101.69")));
        sendTask("PAYMENT_CANCEL", number);
        assertThat(state(number)).isEqualTo("CANCELLED/REFUNDED");
        assertThat(outboxCount("kind = 'PAYMENT_REFUND' AND recipient = :v", "pi_" + number)).isEqualTo(1);
    }

    @Test
    void cancellingAPaymentThatAlreadySucceededConfirmsAnExpiredOrder() throws Exception {
        String sku = shoe("80.00", 5);
        String number = body(start(guestWith(sku), UUID.randomUUID().toString(), ONTARIO)).get("orderNumber").asString();
        jdbc.sql("UPDATE customer_order SET expires_at = now() - INTERVAL '1 minute' WHERE order_number = :n")
                .param("n", number).update();
        orders.expireDue();
        provider.states.put("pi_" + number, new PaymentProvider.Status("SUCCEEDED", new BigDecimal("101.69")));
        sendTask("PAYMENT_CANCEL", number);
        assertThat(state(number)).isEqualTo("CONFIRMED/PAID");
        assertThat(onHand(sku)).isEqualTo(4);
    }

    @Test
    void theSameWebhookArrivingTwiceAtTheSameMomentSellsOnce() throws Exception {
        String sku = shoe("80.00", 5);
        String number = body(start(guestWith(sku), UUID.randomUUID().toString(), ONTARIO)).get("orderNumber").asString();
        CountDownLatch go = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<Integer>> answers = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                answers.add(pool.submit(() -> {
                    go.await();
                    return webhook("evt_twice_" + number, "payment_intent.succeeded", "pi_" + number, FakePaymentProvider.SIGNATURE)
                            .andReturn().getResponse().getStatus();
                }));
            }
            go.countDown();
            for (Future<Integer> answer : answers) {
                assertThat(answer.get()).isEqualTo(200);
            }
        }
        assertThat(state(number)).isEqualTo("CONFIRMED/PAID");
        assertThat(onHand(sku)).isEqualTo(4);
        assertThat(outboxCount("subject = :v", "Order " + number + " confirmed")).isEqualTo(1);
    }

    private interface Step {
        void run() throws Exception;
    }

    /** Runs {@code step} while PostgreSQL refuses rows that break {@code rule}: a failure in the middle of the work. */
    private void whileTheDatabaseRefuses(String table, String rule, Step step) throws Exception {
        jdbc.sql("ALTER TABLE " + table + " ADD CONSTRAINT simulated_failure CHECK (" + rule + ") NOT VALID").update();
        try {
            step.run();
        } finally {
            jdbc.sql("ALTER TABLE " + table + " DROP CONSTRAINT simulated_failure").update();
        }
    }

    /** Runs only this order's outbox task of that kind. */
    private void sendTask(String kind, String number) {
        jdbc.sql("UPDATE outbox_message SET next_attempt_at = now() + interval '1 day' WHERE status = 'PENDING'").update();
        jdbc.sql("UPDATE outbox_message SET next_attempt_at = now() - interval '1 minute' WHERE kind = :k AND subject = :n AND status = 'PENDING'")
                .param("k", kind).param("n", number).update();
        assertThat(outbox.sendDue()).isEqualTo(1);
    }

    private String state(String number) {
        return one("SELECT status || '/' || payment_status FROM customer_order WHERE order_number = :n", number);
    }

    private long orderId(String number) {
        return jdbc.sql("SELECT id FROM customer_order WHERE order_number = :n").param("n", number).query(Long.class).single();
    }

    private int outboxCount(String where, String value) {
        return jdbc.sql("SELECT count(*) FROM outbox_message WHERE " + where).param("v", value).query(Integer.class).single();
    }

    @Test
    void aCancelledOrderStillHoldingMoneyIsRefundedByTheSweep() throws Exception {
        String number = body(start(guestWith(shoe("80.00", 5)), UUID.randomUUID().toString(), ONTARIO)).get("orderNumber").asString();
        String ref = "pi_" + number;
        orders.cancel(orderId(number), null);
        whileTheDatabaseRefuses("customer_order", "order_number <> '" + number + "' OR payment_status <> 'REFUNDED'", () ->
                webhook("evt_sweep_" + number, "payment_intent.succeeded", ref, FakePaymentProvider.SIGNATURE));
        assertThat(state(number)).isEqualTo("CANCELLED/PAID");

        // The provider never sends it again: the sweep finds it.
        orders.expireDue();
        assertThat(state(number)).isEqualTo("CANCELLED/REFUNDED");
        assertThat(outboxCount("kind = 'PAYMENT_REFUND' AND recipient = :v", ref)).isEqualTo(1);
    }

    @Test
    void aLatePaymentThatKeepsFailingDoesNotHoldUpTheOthers() throws Exception {
        String stuck = paidAfterCancelling();
        String other = paidAfterCancelling();
        whileTheDatabaseRefuses("customer_order", "order_number <> '" + stuck + "' OR payment_status <> 'REFUNDED'", orders::expireDue);
        assertThat(state(other)).isEqualTo("CANCELLED/REFUNDED");
        assertThat(state(stuck)).isEqualTo("CANCELLED/PAID");

        orders.expireDue();
        assertThat(state(stuck)).isEqualTo("CANCELLED/REFUNDED");
    }

    /** A cancelled order whose payment arrived, but whose refund failed halfway. */
    private String paidAfterCancelling() throws Exception {
        String number = body(start(guestWith(shoe("80.00", 5)), UUID.randomUUID().toString(), ONTARIO)).get("orderNumber").asString();
        orders.cancel(orderId(number), null);
        whileTheDatabaseRefuses("customer_order", "order_number <> '" + number + "' OR payment_status <> 'REFUNDED'", () ->
                webhook("evt_stuck_" + number, "payment_intent.succeeded", "pi_" + number, FakePaymentProvider.SIGNATURE));
        assertThat(state(number)).isEqualTo("CANCELLED/PAID");
        return number;
    }

    @Test
    void changedDetailsNeverReturnTheOrderWithTheOldOnes() throws Exception {
        Browser guest = guestWith(shoe("80.00", 5));
        String key = UUID.randomUUID().toString();
        start(guest, key, ONTARIO).andExpect(status().isOk());
        start(guest, key, ONTARIO.replace("1 King St W", "99 Queen St W")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CHECKOUT_CHANGED"));
        start(guest, key, ONTARIO).andExpect(status().isOk());
    }

    @Test
    void editingTheDetailsReplacesTheUnpaidOrderThatHoldsTheLastPair() throws Exception {
        String sku = shoe("80.00", 1);
        Browser guest = guestWith(sku);
        String first = body(start(guest, UUID.randomUUID().toString(), ONTARIO)).get("orderNumber").asString();

        // Their own unpaid order does not make the bag or the totals say sold out, and asking changes nothing.
        guest.perform(get("/api/v1/cart")).andExpect(jsonPath("$.readyForCheckout").value(true))
                .andExpect(jsonPath("$.subtotal").value(80.0));
        guest.perform(post("/api/v1/checkout/quote").contentType(MediaType.APPLICATION_JSON).content(ONTARIO))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(101.69));
        assertThat(state(first)).isEqualTo("AWAITING_PAYMENT/PENDING");
        assertThat(reserved(sku)).isEqualTo(1);

        String second = body(start(guest, UUID.randomUUID().toString(), ONTARIO.replace("1 King St W", "99 Queen St W"))
                .andExpect(status().isOk())).get("orderNumber").asString();
        assertThat(second).isNotEqualTo(first);
        assertThat(one("SELECT ship_line1 FROM customer_order WHERE order_number = :n", second)).isEqualTo("99 Queen St W");
        assertThat(state(first)).isEqualTo("CANCELLED/PENDING");
        assertThat(reserved(sku)).isEqualTo(1);
        assertThat(outboxCount("kind = 'PAYMENT_CANCEL' AND subject = :v", first)).isEqualTo(1);
        assertThat(outboxCount("kind = 'EMAIL' AND subject LIKE '%' || :v || '%'", first)).isZero();

        webhook("evt_new_" + second, "payment_intent.succeeded", "pi_" + second, FakePaymentProvider.SIGNATURE).andExpect(status().isOk());
        assertThat(state(second)).isEqualTo("CONFIRMED/PAID");
        assertThat(onHand(sku)).isZero();
        // The first card form was still open in another tab and got paid too: that money goes back.
        webhook("evt_old_" + first, "payment_intent.succeeded", "pi_" + first, FakePaymentProvider.SIGNATURE).andExpect(status().isOk());
        assertThat(state(first)).isEqualTo("CANCELLED/REFUNDED");
    }

    @Test
    void someoneElsesUnpaidOrderStillHoldsTheLastPair() throws Exception {
        String sku = shoe("80.00", 1);
        Browser one = guestWith(sku);
        Browser two = guestWith(sku);
        start(one, UUID.randomUUID().toString(), ONTARIO).andExpect(status().isOk());
        two.perform(get("/api/v1/cart")).andExpect(jsonPath("$.readyForCheckout").value(false));
        start(two, UUID.randomUUID().toString(), ONTARIO).andExpect(status().isConflict());
    }

    @Test
    void anEarlierOrderThatWasJustPaidIsConfirmedInsteadOfBuyingTwice() throws Exception {
        String sku = shoe("80.00", 5);
        Browser guest = guestWith(sku);
        String first = body(start(guest, UUID.randomUUID().toString(), ONTARIO)).get("orderNumber").asString();
        provider.states.put("pi_" + first, new PaymentProvider.Status("SUCCEEDED", new BigDecimal("101.69")));
        start(guest, UUID.randomUUID().toString(), ONTARIO.replace("1 King St W", "99 Queen St W"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CHECKOUT_CHANGED"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString(first)));
        assertThat(state(first)).isEqualTo("CONFIRMED/PAID");
        assertThat(onHand(sku)).isEqualTo(4);
        assertThat(provider.starts.get()).isEqualTo(1);
    }

    /** Puts a new code on the bag: 10% off, {@code uses} uses in total. */
    private String couponOn(Browser b, int uses) throws Exception {
        String code = CatalogueFixtures.unique("L").toUpperCase().replace("-", "");
        jdbc.sql("INSERT INTO coupon (code, description, type, value, total_limit) VALUES (:c, 'Ten', 'PERCENT', 10, :n)")
                .param("c", code).param("n", uses).update();
        b.perform(put("/api/v1/cart/coupon").contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + code + "\"}"))
                .andExpect(status().isOk());
        return code;
    }

    private void expire(String number) {
        jdbc.sql("UPDATE customer_order SET expires_at = now() - INTERVAL '1 minute' WHERE order_number = :n").param("n", number).update();
        orders.expireDue();
        assertThat(state(number)).startsWith("EXPIRED/");
    }

    private int used(String code) {
        return jdbc.sql("SELECT times_used FROM coupon WHERE code = :c").param("c", code).query(Integer.class).single();
    }

    @Test
    void aLatePaymentTakesItsCouponUseAgain() throws Exception {
        Browser guest = guestWith(shoe("80.00", 5));
        String code = couponOn(guest, 1);
        String number = body(start(guest, UUID.randomUUID().toString(), ONTARIO)).get("orderNumber").asString();
        expire(number);
        assertThat(used(code)).isZero();
        // The code ended in the meantime: they ordered in time, so it still counts for them.
        jdbc.sql("UPDATE coupon SET ends_at = now() - INTERVAL '1 second' WHERE code = :c").param("c", code).update();
        webhook("evt_lc_" + number, "payment_intent.succeeded", "pi_" + number, FakePaymentProvider.SIGNATURE).andExpect(status().isOk());
        assertThat(state(number)).isEqualTo("CONFIRMED/PAID");
        assertThat(used(code)).isEqualTo(1);
        assertThat(one("SELECT status FROM coupon_redemption WHERE reference = :n", number)).isEqualTo("REDEEMED");
    }

    @Test
    void aLatePaymentWhoseCouponWasUsedUpMeanwhileIsRefunded() throws Exception {
        String sku = shoe("80.00", 5);
        Browser guest = guestWith(sku);
        String code = couponOn(guest, 1);
        String number = body(start(guest, UUID.randomUUID().toString(), ONTARIO)).get("orderNumber").asString();
        expire(number);
        jdbc.sql("UPDATE coupon SET times_used = 1 WHERE code = :c").param("c", code).update(); // someone else got the last use
        webhook("evt_lu_" + number, "payment_intent.succeeded", "pi_" + number, FakePaymentProvider.SIGNATURE).andExpect(status().isOk());
        assertThat(state(number)).isEqualTo("CANCELLED/REFUNDED");
        assertThat(used(code)).isEqualTo(1);
        assertThat(onHand(sku)).isEqualTo(5);
        assertThat(reserved(sku)).isZero();
        // The pair did not sell out, so the email must not say so.
        assertThat(one("SELECT body_text FROM outbox_message WHERE subject = 'Your order ' || :n || ' was refunded'", number))
                .doesNotContain("sold out").contains("refunded");
    }

    @Test
    void aDeclinedCardThenAnotherOnePaysOnceAndSellsOnce() throws Exception {
        String sku = shoe("80.00", 5);
        Browser guest = guestWith(sku);
        JsonNode started = body(start(guest, UUID.randomUUID().toString(), ONTARIO));
        String number = started.get("orderNumber").asString();
        String ref = "pi_" + number;
        webhook("evt_no1_" + number, "payment_intent.payment_failed", ref, FakePaymentProvider.SIGNATURE).andExpect(status().isOk());
        webhook("evt_no2_" + number, "payment_intent.payment_failed", ref, FakePaymentProvider.SIGNATURE).andExpect(status().isOk());
        assertThat(state(number)).isEqualTo("AWAITING_PAYMENT/FAILED");
        assertThat(reserved(sku)).isEqualTo(1);

        // Trying again is the same order and the same payment.
        JsonNode again = body(guest.perform(post("/api/v1/checkout/" + number + "/pay")).andExpect(status().isOk()));
        assertThat(again.get("clientSecret").asString()).isEqualTo(started.get("clientSecret").asString());
        assertThat(provider.starts.get()).isEqualTo(1);
        new Browser(mvc).perform(post("/api/v1/checkout/" + number + "/pay")).andExpect(status().isNotFound());

        webhook("evt_yes_" + number, "payment_intent.succeeded", ref, FakePaymentProvider.SIGNATURE).andExpect(status().isOk());
        assertThat(state(number)).isEqualTo("CONFIRMED/PAID");
        assertThat(onHand(sku)).isEqualTo(4);
        assertThat(reserved(sku)).isZero();
        assertThat(outboxCount("subject = :v", "Order " + number + " confirmed")).isEqualTo(1);
        assertThat(body(guest.perform(post("/api/v1/checkout/" + number + "/pay"))).has("clientSecret")).isFalse();
    }

    @Test
    void theServerSideCheckSeesAFailedTryAndTheNextOne() throws Exception {
        Browser guest = guestWith(shoe("80.00", 5));
        String number = body(start(guest, UUID.randomUUID().toString(), ONTARIO)).get("orderNumber").asString();
        // No webhook arrived: each time the customer comes back, the server asks the provider.
        for (String[] step : new String[][] {{"FAILED", "FAILED"}, {"PROCESSING", "PENDING"}, {"FAILED", "FAILED"}, {"SUCCEEDED", "PAID"}}) {
            provider.states.put("pi_" + number, new PaymentProvider.Status(step[0], new BigDecimal("101.69")));
            guest.perform(post("/api/v1/checkout/" + number + "/confirm")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.paymentStatus").value(step[1]));
        }
    }

    @Test
    void twoShoppersWithTheSameSizesInOppositeOrderBothFinish() throws Exception {
        String one = shoe("80.00", 200);
        String two = shoe("90.00", 200);
        try (ExecutorService pool = Executors.newFixedThreadPool(6)) {
            for (int round = 0; round < 8; round++) {
                List<Browser> shoppers = new ArrayList<>();
                for (int i = 0; i < 6; i++) {
                    Browser b = guestWith(i % 2 == 0 ? one : two);
                    b.perform(post("/api/v1/cart/items").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"sku\":\"%s\",\"quantity\":1}".formatted(i % 2 == 0 ? two : one))).andExpect(status().isOk());
                    shoppers.add(b);
                }
                CountDownLatch go = new CountDownLatch(1);
                List<Future<Integer>> answers = new ArrayList<>();
                for (Browser b : shoppers) {
                    answers.add(pool.submit(() -> {
                        go.await();
                        return start(b, UUID.randomUUID().toString(), ONTARIO).andReturn().getResponse().getStatus();
                    }));
                }
                go.countDown();
                for (Future<Integer> answer : answers) {
                    assertThat(answer.get()).isEqualTo(200);
                }
            }
        }
    }

    @Test
    void expiringSeveralOrdersNeverHoldsOneOrdersStockWhileWaitingForAnother() throws Exception {
        String first = shoe("80.00", 5);
        String second = shoe("80.00", 5);
        String a = body(start(guestWith(first), UUID.randomUUID().toString(), ONTARIO)).get("orderNumber").asString();
        String b = body(start(guestWith(second), UUID.randomUUID().toString(), ONTARIO)).get("orderNumber").asString();
        jdbc.sql("UPDATE customer_order SET expires_at = now() - INTERVAL '2 hours' WHERE order_number = :n").param("n", a).update();
        jdbc.sql("UPDATE customer_order SET expires_at = now() - INTERVAL '1 hour' WHERE order_number = :n").param("n", b).update();
        String lock = "SELECT i.variant_id FROM inventory i JOIN product_variant v ON v.id = i.variant_id WHERE v.sku = :s FOR UPDATE OF i";
        try (ExecutorService pool = Executors.newFixedThreadPool(1)) {
            Future<Integer> job = tx.execute(s -> {
                jdbc.sql(lock).param("s", second).query(Long.class).list();
                Future<Integer> running = pool.submit(orders::expireDue); // stops at the second order
                try {
                    Thread.sleep(1500);
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                jdbc.sql("SET LOCAL lock_timeout = '2s'").update();
                jdbc.sql(lock).param("s", first).query(Long.class).list(); // free: the first order is already done
                return running;
            });
            assertThat(job.get()).isGreaterThanOrEqualTo(2);
        }
        assertThat(state(a)).isEqualTo("EXPIRED/PENDING");
        assertThat(state(b)).isEqualTo("EXPIRED/PENDING");
    }

    @Test
    void aGuestWhoSignsInWhilePayingKeepsTheOrderAndAnEmptyBag() throws Exception {
        for (boolean paidFirst : new boolean[] {true, false}) {
            Browser guest = guestWith(shoe("80.00", 5));
            String number = body(start(guest, UUID.randomUUID().toString(), ONTARIO).andExpect(status().isOk())).get("orderNumber").asString();
            if (paidFirst) {
                webhook("evt_in_" + number, "payment_intent.succeeded", "pi_" + number, FakePaymentProvider.SIGNATURE);
            }
            com.blockandsole.auth.AuthTestSupport.signUp(guest, jdbc, com.blockandsole.auth.AuthTestSupport.newEmail());
            webhook("evt_in_" + number, "payment_intent.succeeded", "pi_" + number, FakePaymentProvider.SIGNATURE);
            guest.perform(post("/api/v1/checkout/" + number + "/confirm")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CONFIRMED"));
            guest.perform(get("/api/v1/cart")).andExpect(jsonPath("$.itemCount").value(0));
        }
    }
}
