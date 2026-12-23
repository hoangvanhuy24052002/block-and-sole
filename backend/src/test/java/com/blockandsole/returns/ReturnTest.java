package com.blockandsole.returns;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.auth.AuthTestSupport;
import com.blockandsole.catalog.CatalogueFixtures;
import com.blockandsole.order.OrderTestSupport;
import com.blockandsole.payment.FakePaymentProvider;
import java.awt.Color;
import java.math.BigDecimal;
import java.util.List;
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

/** Returns and exchanges (Phase 11): request, ownership, approve, receive and restock, refund, exchange, store drop-off. */
@IntegrationTest
@Import(CatalogueFixtures.class)
class ReturnTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired CatalogueFixtures fx;
    @Autowired ObjectMapper json;
    @Autowired FakePaymentProvider provider;
    @Autowired org.springframework.transaction.support.TransactionTemplate tx;

    @BeforeEach
    void setUp() {
        provider.reset();
    }

    /** A published shoe with sizes 9, 10 and 11 (in that order) and the given stock of each. */
    private List<String> shoe(String price, int s9, int s10, int s11) {
        String brandSlug = CatalogueFixtures.unique("brand");
        long brand = fx.brand(brandSlug, "Brand " + brandSlug);
        fx.category("men", "Men");
        long category = fx.category("men/" + CatalogueFixtures.unique("cat"), "Return test");
        long product = fx.product(CatalogueFixtures.unique("rt"), "Return Runner", brand, "MEN", category, "x");
        long colour = fx.colourway(product, "Cloud", "white", price, null, 0);
        fx.sizes(colour, s9, s10, s11);
        fx.primaryImage(colour, Color.WHITE);
        fx.publish(product);
        return jdbc.sql("SELECT sku FROM product_variant WHERE colourway_id = :c ORDER BY size_sort").param("c", colour)
                .query(String.class).list();
    }

    private String buy(Browser b, String sku, String email, int quantity) throws Exception {
        b.perform(post("/api/v1/cart/items").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"%s\",\"quantity\":%d}".formatted(sku, quantity))).andExpect(status().isOk());
        String body = b.perform(post("/api/v1/checkout").header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(OrderTestSupport.ONTARIO.formatted(email)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String number = json.readTree(body).get("orderNumber").asString();
        mvc.perform(post("/api/v1/payments/stripe/webhook").contentType(MediaType.APPLICATION_JSON)
                        .header("Stripe-Signature", FakePaymentProvider.SIGNATURE)
                        .content(FakePaymentProvider.event("evt_" + number, "payment_intent.succeeded", "pi_" + number)))
                .andExpect(status().isOk());
        return number;
    }

    /** Marks the order delivered {@code daysAgo} days ago (the steps themselves are covered by the order tests). */
    private void deliver(String number, int daysAgo) {
        jdbc.sql("UPDATE customer_order SET status = 'DELIVERED' WHERE order_number = :n").param("n", number).update();
        jdbc.sql("""
                        INSERT INTO order_status_history (order_id, field, from_status, to_status, note, created_at)
                        SELECT id, 'ORDER', 'CONFIRMED', 'DELIVERED', 'test', now() - make_interval(days => :d)
                        FROM customer_order WHERE order_number = :n""")
                .param("n", number).param("d", daysAgo).update();
    }

    private long itemId(String number) {
        return jdbc.sql("SELECT oi.id FROM order_item oi JOIN customer_order o ON o.id = oi.order_id WHERE o.order_number = :n")
                .param("n", number).query(Long.class).single();
    }

    private int onHand(String sku) {
        return jdbc.sql("SELECT sum(i.on_hand) FROM inventory i JOIN product_variant v ON v.id = i.variant_id WHERE v.sku = :s")
                .param("s", sku).query(Integer.class).single();
    }

    private long warehouse() {
        return jdbc.sql("SELECT id FROM location WHERE code = 'WH-TEST'").query(Long.class).single();
    }

    private int emails(String email, String subjectPart) {
        return jdbc.sql("SELECT count(*) FROM outbox_message WHERE recipient = :e AND subject LIKE :s")
                .param("e", email).param("s", "%" + subjectPart + "%").query(Integer.class).single();
    }

    private Browser staff(String role) throws Exception {
        Browser b = new Browser(mvc);
        AuthTestSupport.signInStaff(b, jdbc, newEmail(), role);
        return b;
    }

    private JsonNode send(Browser b, String path, String body, int expected) throws Exception {
        String text = b.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body == null ? "{}" : body))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return text.isEmpty() ? null : json.readTree(text);
    }

    private JsonNode read(Browser b, String path, int expected) throws Exception {
        String text = b.perform(get(path)).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return text.isEmpty() ? null : json.readTree(text);
    }

    private static String request(String type, String method, String reason, long itemId, int quantity, String exchangeSku) {
        return """
                {"type":"%s","method":"%s","reason":"%s","comment":"Test","items":[{"orderItemId":%d,"quantity":%d%s}]}"""
                .formatted(type, method, reason, itemId, quantity, exchangeSku == null ? "" : ",\"exchangeSku\":\"" + exchangeSku + "\"");
    }

    @Test
    void aCustomerReturnsAPairThatIsInspectedRestockedAndRefunded() throws Exception {
        List<String> skus = shoe("100.00", 0, 0, 3);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.signUp(customer, jdbc, email);
        String number = buy(customer, skus.get(2), email, 1);
        long item = itemId(number);

        // Not delivered yet: no return.
        JsonNode early = read(customer, "/api/v1/account/orders/" + number + "/return-options", 200);
        assertThat(early.get("eligible").asBoolean()).isFalse();
        assertThat(send(customer, "/api/v1/account/orders/" + number + "/returns", request("RETURN", "MAIL", "TOO_SMALL", item, 1, null), 409)
                .get("code").asString()).isEqualTo("ORDER_STATE");

        deliver(number, 2);
        JsonNode options = read(customer, "/api/v1/account/orders/" + number + "/return-options", 200);
        assertThat(options.get("eligible").asBoolean()).isTrue();
        assertThat(options.get("items").get(0).get("returnable").asInt()).isEqualTo(1);
        assertThat(options.get("items").get(0).get("paidPerUnit").decimalValue()).isEqualByComparingTo("113.00");
        assertThat(options.get("items").get(0).get("exchangeSizes")).hasSize(2);

        // Too many units, a size for a refund, and gift-free validation.
        assertThat(send(customer, "/api/v1/account/orders/" + number + "/returns", request("RETURN", "MAIL", "TOO_SMALL", item, 2, null), 400)
                .get("errors").get(0).get("field").asString()).isEqualTo("items[0].quantity");

        JsonNode created = send(customer, "/api/v1/account/orders/" + number + "/returns",
                request("RETURN", "MAIL", "TOO_SMALL", item, 1, null), 201);
        String rn = created.get("returnNumber").asString();
        assertThat(rn).matches("RT-[0-9A-Z]{8}");
        assertThat(created.get("status").asString()).isEqualTo("REQUESTED");
        assertThat(emails(email, "received your return request " + rn)).isEqualTo(1);
        // The unit is taken now.
        assertThat(read(customer, "/api/v1/account/orders/" + number + "/return-options", 200).get("eligible").asBoolean()).isFalse();
        assertThat(read(customer, "/api/v1/account/returns", 200).get("items").get(0).get("returnNumber").asString()).isEqualTo(rn);

        // Another customer cannot see or use it: 404, never 403.
        Browser other = new Browser(mvc);
        AuthTestSupport.signUp(other, jdbc, newEmail());
        read(other, "/api/v1/account/returns/" + rn, 404);
        read(other, "/api/v1/account/orders/" + number + "/return-options", 404);
        send(other, "/api/v1/account/orders/" + number + "/returns", request("RETURN", "MAIL", "TOO_SMALL", item, 1, null), 404);
        // A customer cannot reach the staff screens.
        read(customer, "/api/v1/admin/returns/" + rn, 403);

        Browser manager = staff("ORDER_MANAGER");
        assertThat(read(manager, "/api/v1/admin/returns?status=REQUESTED&q=" + rn, 200).get("items").get(0).get("returnNumber").asString())
                .isEqualTo(rn);
        // Steps only in order.
        String inspect = "{\"locationId\":%d,\"items\":[{\"returnItemId\":%d,\"condition\":\"SELLABLE\"}]}";
        long returnItem = read(manager, "/api/v1/admin/returns/" + rn, 200).get("items").get(0).get("id").asLong();
        assertThat(send(manager, "/api/v1/admin/returns/" + rn + "/receive", inspect.formatted(warehouse(), returnItem), 409)
                .get("code").asString()).isEqualTo("ORDER_STATE");
        JsonNode approved = send(manager, "/api/v1/admin/returns/" + rn + "/approve", null, 200);
        assertThat(approved.get("status").asString()).isEqualTo("APPROVED");
        assertThat(approved.get("actions").get("receive").asBoolean()).isTrue();
        assertThat(emails(email, "is approved")).isEqualTo(1);

        int before = onHand(skus.get(2));
        JsonNode received = send(manager, "/api/v1/admin/returns/" + rn + "/receive", inspect.formatted(warehouse(), returnItem), 200);
        assertThat(received.get("status").asString()).isEqualTo("RECEIVED");
        assertThat(onHand(skus.get(2))).isEqualTo(before + 1);
        assertThat(jdbc.sql("SELECT count(*) FROM stock_movement WHERE reason = 'RETURNED' AND reference = :r").param("r", rn)
                .query(Integer.class).single()).isEqualTo(1);
        assertThat(received.get("items").get(0).get("maxRefund").decimalValue()).isEqualByComparingTo("113.00");
        assertThat(received.get("deliveryRefund").decimalValue()).isEqualByComparingTo("0.00");

        // More than was paid, or less without a note, is refused.
        String refund = "{\"items\":[{\"returnItemId\":%d,\"amount\":%s%s}]}";
        send(manager, "/api/v1/admin/returns/" + rn + "/refund", refund.formatted(returnItem, "113.01", ""), 400);
        assertThat(send(manager, "/api/v1/admin/returns/" + rn + "/refund", refund.formatted(returnItem, "100.00", ""), 400)
                .get("errors").get(0).get("field").asString()).isEqualTo("items[0].note");
        // Store staff cannot refund.
        JsonNode done = send(manager, "/api/v1/admin/returns/" + rn + "/refund", refund.formatted(returnItem, "113.00", ""), 200);
        assertThat(done.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(done.get("refundAmount").decimalValue()).isEqualByComparingTo("113.00");
        assertThat(jdbc.sql("""
                        SELECT r.reason || ':' || r.amount FROM refund r JOIN customer_order o ON o.id = r.order_id
                        WHERE o.order_number = :n""").param("n", number).query(String.class).single()).isEqualTo("RETURN:113.00");
        assertThat(jdbc.sql("SELECT payment_status FROM customer_order WHERE order_number = :n").param("n", number)
                .query(String.class).single()).isEqualTo("REFUNDED");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_message WHERE kind = 'REFUND' AND subject = :n").param("n", number)
                .query(Integer.class).single()).isEqualTo(1);
        assertThat(emails(email, "refunded $113.00 for return " + rn)).isEqualTo(1);
        JsonNode mine = read(customer, "/api/v1/account/returns/" + rn, 200);
        assertThat(mine.get("history")).hasSize(4);
        assertThat(mine.get("items").get(0).get("condition").asString()).isEqualTo("SELLABLE");
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE entity_id = :r").param("r", rn).query(Integer.class).single())
                .isEqualTo(3);
    }

    @Test
    void theReturnWindowAndRefundedOrdersAreRespected() throws Exception {
        List<String> skus = shoe("80.00", 0, 0, 3);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.signUp(customer, jdbc, email);
        String number = buy(customer, skus.get(2), email, 1);
        deliver(number, 31);
        JsonNode options = read(customer, "/api/v1/account/orders/" + number + "/return-options", 200);
        assertThat(options.get("eligible").asBoolean()).isFalse();
        assertThat(options.get("notEligibleReason").asString()).contains("30-day");
        send(customer, "/api/v1/account/orders/" + number + "/returns",
                request("RETURN", "MAIL", "TOO_BIG", itemId(number), 1, null), 409);
    }

    @Test
    void aGuestReturnsFromTrackOrderAndADamagedItemGetsItsDeliveryBack() throws Exception {
        // $50 shoe, standard delivery $9.99, Ontario HST: total (50 + 9.99) × 1.13 = $67.79.
        List<String> skus = shoe("50.00", 0, 0, 3);
        Browser guest = new Browser(mvc);
        String email = "guest-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        String number = buy(guest, skus.get(2), email, 1);
        deliver(number, 1);
        long item = itemId(number);

        Browser stranger = new Browser(mvc);
        String lookup = "{\"orderNumber\":\"%s\",\"email\":\"%s\"}";
        send(stranger, "/api/v1/orders/track/return-options", lookup.formatted(number, "someone@example.com"), 404);
        JsonNode options = send(stranger, "/api/v1/orders/track/return-options", lookup.formatted(number, email.toUpperCase()), 200);
        assertThat(options.get("eligible").asBoolean()).isTrue();
        String body = "{\"orderNumber\":\"%s\",\"email\":\"%s\",\"request\":%s}".formatted(number, email,
                request("RETURN", "STORE", "DAMAGED", item, 1, null));
        String rn = send(stranger, "/api/v1/orders/track/returns", body, 201).get("returnNumber").asString();
        assertThat(send(stranger, "/api/v1/orders/track/return-options", lookup.formatted(number, email), 200)
                .get("returns").get(0).get("returnNumber").asString()).isEqualTo(rn);

        Browser manager = staff("ORDER_MANAGER");
        send(manager, "/api/v1/admin/returns/" + rn + "/approve", null, 200);
        long returnItem = read(manager, "/api/v1/admin/returns/" + rn, 200).get("items").get(0).get("id").asLong();
        int before = onHand(skus.get(2));
        JsonNode received = send(manager, "/api/v1/admin/returns/" + rn + "/receive", """
                {"locationId":%d,"items":[{"returnItemId":%d,"condition":"NOT_SELLABLE","note":"Sole split"}]}"""
                .formatted(warehouse(), returnItem), 200);
        // Not fit to sell: accepted, but no sellable stock.
        assertThat(onHand(skus.get(2))).isEqualTo(before);
        assertThat(received.get("items").get(0).get("maxRefund").decimalValue()).isEqualByComparingTo("56.50");
        assertThat(received.get("deliveryRefund").decimalValue()).isEqualByComparingTo("11.29");
        JsonNode done = send(manager, "/api/v1/admin/returns/" + rn + "/refund",
                "{\"items\":[{\"returnItemId\":%d,\"amount\":56.50}]}".formatted(returnItem), 200);
        assertThat(done.get("refundAmount").decimalValue()).isEqualByComparingTo("67.79");
        assertThat(done.get("deliveryRefunded").asBoolean()).isTrue();
        assertThat(jdbc.sql("SELECT refunded_total FROM customer_order WHERE order_number = :n").param("n", number)
                .query(BigDecimal.class).single()).isEqualByComparingTo("67.79");
        assertThat(emails(email, "refunded $67.79")).isEqualTo(1);
    }

    @Test
    void anExchangeHoldsTheNewSizeAndSendsItOnceThePairArrives() throws Exception {
        List<String> skus = shoe("120.00", 2, 1, 0);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.signUp(customer, jdbc, email);
        String number = buy(customer, skus.get(0), email, 1);
        deliver(number, 3);
        long item = itemId(number);

        // Size 11 is sold out, size 10 is not.
        assertThat(send(customer, "/api/v1/account/orders/" + number + "/returns",
                request("EXCHANGE", "MAIL", "TOO_SMALL", item, 1, skus.get(2)), 400).get("errors").get(0).get("code").asString())
                .isEqualTo("OutOfStock");
        send(customer, "/api/v1/account/orders/" + number + "/returns", request("EXCHANGE", "MAIL", "TOO_SMALL", item, 1, null), 400);
        String rn = send(customer, "/api/v1/account/orders/" + number + "/returns",
                request("EXCHANGE", "MAIL", "TOO_SMALL", item, 1, skus.get(1)), 201).get("returnNumber").asString();

        Browser manager = staff("ORDER_MANAGER");
        JsonNode approved = send(manager, "/api/v1/admin/returns/" + rn + "/approve", null, 200);
        String replacement = approved.get("replacementOrderNumber").asString();
        assertThat(replacement).matches("BS-[0-9A-Z]{8}");
        assertThat(approved.get("actions").get("refund").asBoolean()).isFalse();
        // The new size is taken out of stock now, in a free confirmed order that waits.
        assertThat(onHand(skus.get(1))).isZero();
        JsonNode order = read(manager, "/api/v1/admin/orders/" + replacement, 200);
        assertThat(order.get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(order.get("total").decimalValue()).isEqualByComparingTo("0.00");
        assertThat(order.get("heldForReturn").asBoolean()).isTrue();
        assertThat(order.get("exchangeFor").asString()).isEqualTo(rn);
        assertThat(order.get("actions").get("start").asBoolean()).isFalse();
        assertThat(order.get("actions").get("cancel").asBoolean()).isFalse();
        send(manager, "/api/v1/admin/orders/" + replacement + "/start", null, 409);
        // The customer sees it and cannot cancel it on its own.
        JsonNode theirs = read(customer, "/api/v1/account/orders/" + replacement, 200);
        assertThat(theirs.get("exchangeFor").asString()).isEqualTo(rn);
        assertThat(theirs.get("cancellable").asBoolean()).isFalse();
        send(customer, "/api/v1/account/orders/" + replacement + "/cancel", null, 409);

        long returnItem = approved.get("items").get(0).get("id").asLong();
        int before = onHand(skus.get(0));
        JsonNode done = send(manager, "/api/v1/admin/returns/" + rn + "/receive",
                "{\"locationId\":%d,\"items\":[{\"returnItemId\":%d,\"condition\":\"SELLABLE\"}]}".formatted(warehouse(), returnItem), 200);
        assertThat(done.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(onHand(skus.get(0))).isEqualTo(before + 1);
        JsonNode released = read(manager, "/api/v1/admin/orders/" + replacement, 200);
        assertThat(released.get("heldForReturn").asBoolean()).isFalse();
        assertThat(released.get("actions").get("start").asBoolean()).isTrue();
        assertThat(emails(email, "exchange " + rn + " is complete")).isEqualTo(1);
        // Exchange replacements are not sales.
        assertThat(jdbc.sql("SELECT count(*) FROM refund r JOIN customer_order o ON o.id = r.order_id WHERE o.order_number = :n")
                .param("n", number).query(Integer.class).single()).isZero();
    }

    @Test
    void aRefusedExchangePairCancelsTheReplacementAndGivesTheSizeBack() throws Exception {
        List<String> skus = shoe("120.00", 1, 1, 0);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.signUp(customer, jdbc, email);
        String number = buy(customer, skus.get(0), email, 1);
        deliver(number, 3);
        String rn = send(customer, "/api/v1/account/orders/" + number + "/returns",
                request("EXCHANGE", "STORE", "TOO_SMALL", itemId(number), 1, skus.get(1)), 201).get("returnNumber").asString();
        Browser manager = staff("ORDER_MANAGER");
        JsonNode approved = send(manager, "/api/v1/admin/returns/" + rn + "/approve", null, 200);
        String replacement = approved.get("replacementOrderNumber").asString();
        assertThat(onHand(skus.get(1))).isZero();
        long returnItem = approved.get("items").get(0).get("id").asLong();
        // A refusal needs a reason.
        send(manager, "/api/v1/admin/returns/" + rn + "/receive",
                "{\"locationId\":%d,\"items\":[{\"returnItemId\":%d,\"condition\":\"REFUSED\"}]}".formatted(warehouse(), returnItem), 400);
        send(manager, "/api/v1/admin/returns/" + rn + "/receive", """
                {"locationId":%d,"items":[{"returnItemId":%d,"condition":"REFUSED","note":"Worn outdoors"}]}"""
                .formatted(warehouse(), returnItem), 200);
        assertThat(read(manager, "/api/v1/admin/orders/" + replacement, 200).get("status").asString()).isEqualTo("CANCELLED");
        assertThat(onHand(skus.get(1))).isEqualTo(1);
        assertThat(onHand(skus.get(0))).isZero();
    }

    @Test
    void storeStaffReceiveDropOffsAtTheirOwnStoreOnly() throws Exception {
        List<String> skus = shoe("90.00", 0, 0, 4);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.signUp(customer, jdbc, email);
        String number = buy(customer, skus.get(2), email, 2);
        deliver(number, 1);
        long item = itemId(number);
        String store = send(customer, "/api/v1/account/orders/" + number + "/returns",
                request("RETURN", "STORE", "CHANGED_MIND", item, 1, null), 201).get("returnNumber").asString();
        String mail = send(customer, "/api/v1/account/orders/" + number + "/returns",
                request("RETURN", "MAIL", "CHANGED_MIND", item, 1, null), 201).get("returnNumber").asString();
        Browser manager = staff("ORDER_MANAGER");
        send(manager, "/api/v1/admin/returns/" + store + "/approve", null, 200);
        send(manager, "/api/v1/admin/returns/" + mail + "/approve", null, 200);

        long storeId = jdbc.sql("""
                        INSERT INTO location (code, name, type, ships_online, city, province)
                        VALUES (:c, 'Return store', 'STORE', FALSE, 'Toronto', 'ON') RETURNING id""")
                .param("c", "ST-R" + UUID.randomUUID().toString().substring(0, 6).toUpperCase()).query(Long.class).single();
        Browser clerk = new Browser(mvc);
        long clerkId = AuthTestSupport.signInStaff(clerk, jdbc, newEmail(), "STAFF");
        jdbc.sql("UPDATE app_user SET assigned_location_id = :s WHERE id = :id").param("s", storeId).param("id", clerkId).update();

        read(clerk, "/api/v1/admin/returns/" + mail, 404);
        JsonNode seen = read(clerk, "/api/v1/admin/returns/" + store, 200);
        assertThat(seen.get("actions").get("approve").asBoolean()).isFalse();
        assertThat(seen.get("actions").get("receive").asBoolean()).isTrue();
        send(clerk, "/api/v1/admin/returns/" + store + "/reject", "{\"reason\":\"Not ours to decide\"}", 403);
        long returnItem = seen.get("items").get(0).get("id").asLong();
        // Whatever location is sent, store staff receive at their own store.
        JsonNode received = send(clerk, "/api/v1/admin/returns/" + store + "/receive",
                "{\"locationId\":%d,\"items\":[{\"returnItemId\":%d,\"condition\":\"SELLABLE\"}]}".formatted(warehouse(), returnItem), 200);
        assertThat(received.get("receivedAt").get("id").asLong()).isEqualTo(storeId);
        assertThat(received.get("actions").get("refund").asBoolean()).isFalse();
        assertThat(jdbc.sql("""
                        SELECT i.on_hand FROM inventory i JOIN product_variant v ON v.id = i.variant_id
                        WHERE v.sku = :s AND i.location_id = :l""").param("s", skus.get(2)).param("l", storeId)
                .query(Integer.class).single()).isEqualTo(1);
        send(clerk, "/api/v1/admin/returns/" + store + "/refund",
                "{\"items\":[{\"returnItemId\":%d,\"amount\":1.00,\"note\":\"x\"}]}".formatted(returnItem), 403);
        assertThat(read(clerk, "/api/v1/admin/returns", 200).get("items").toString()).doesNotContain(mail);
    }

    @Test
    void staffCancelOneItemBeforePackingAndItIsRestockedAndRefunded() throws Exception {
        List<String> skus = shoe("100.00", 0, 0, 3);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.signUp(customer, jdbc, email);
        String number = buy(customer, skus.get(2), email, 2);
        long item = itemId(number);
        Browser manager = staff("ORDER_MANAGER");
        int before = onHand(skus.get(2));
        assertThat(read(manager, "/api/v1/admin/orders/" + number, 200).get("actions").get("cancelItems").asBoolean()).isTrue();
        send(manager, "/api/v1/admin/orders/" + number + "/cancel-items",
                "{\"items\":[{\"itemId\":%d,\"quantity\":3}],\"reason\":\"Damaged in the warehouse\"}".formatted(item), 400);
        JsonNode after = send(manager, "/api/v1/admin/orders/" + number + "/cancel-items",
                "{\"items\":[{\"itemId\":%d,\"quantity\":1}],\"reason\":\"Damaged in the warehouse\"}".formatted(item), 200);
        assertThat(after.get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(after.get("paymentStatus").asString()).isEqualTo("PARTIALLY_REFUNDED");
        assertThat(after.get("refundedTotal").decimalValue()).isEqualByComparingTo("113.00");
        assertThat(after.get("items").get(0).get("cancelledQuantity").asInt()).isEqualTo(1);
        assertThat(onHand(skus.get(2))).isEqualTo(before + 1);
        assertThat(emails(email, "Part of order " + number + " was cancelled")).isEqualTo(1);
        // Cancelling the rest cancels the order, refunds what is left and never restocks a unit twice.
        JsonNode cancelled = send(manager, "/api/v1/admin/orders/" + number + "/cancel",
                "{\"reason\":\"Customer asked by phone\"}", 200);
        assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
        assertThat(cancelled.get("refundedTotal").decimalValue()).isEqualByComparingTo("226.00");
        assertThat(onHand(skus.get(2))).isEqualTo(before + 2);
    }

    @Test
    void aReturnedItemStaffAlreadyRefundedInPartGivesBackOnlyTheRest() throws Exception {
        List<String> skus = shoe("100.00", 0, 0, 3);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.signUp(customer, jdbc, email);
        String number = buy(customer, skus.get(2), email, 1);
        long item = itemId(number);
        Browser manager = staff("ORDER_MANAGER");
        send(manager, "/api/v1/admin/orders/" + number + "/refunds", """
                {"amount":20.00,"reason":"DAMAGED","refundedSoFar":0,"items":[{"itemId":%d,"quantity":1}]}""".formatted(item), 201);
        deliver(number, 2);
        String rn = send(customer, "/api/v1/account/orders/" + number + "/returns", request("RETURN", "MAIL", "TOO_SMALL", item, 1, null), 201)
                .get("returnNumber").asString();
        send(manager, "/api/v1/admin/returns/" + rn + "/approve", null, 200);
        long returnItem = read(manager, "/api/v1/admin/returns/" + rn, 200).at("/items/0/id").asLong();
        JsonNode received = send(manager, "/api/v1/admin/returns/" + rn + "/receive",
                "{\"locationId\":%d,\"items\":[{\"returnItemId\":%d,\"condition\":\"SELLABLE\"}]}".formatted(warehouse(), returnItem), 200);
        assertThat(received.at("/items/0/maxRefund").decimalValue()).isEqualByComparingTo("93.00");
        JsonNode done = send(manager, "/api/v1/admin/returns/" + rn + "/refund",
                "{\"items\":[{\"returnItemId\":%d,\"amount\":93.00}]}".formatted(returnItem), 200);
        assertThat(done.get("refundAmount").decimalValue()).isEqualByComparingTo("93.00");
        assertThat(done.at("/items/0/maxRefund").decimalValue()).isEqualByComparingTo("93.00");
    }

    private long itemId(String number, String sku) {
        return jdbc.sql("SELECT oi.id FROM order_item oi JOIN customer_order o ON o.id = oi.order_id WHERE o.order_number = :n AND oi.sku = :s")
                .param("n", number).param("s", sku).query(Long.class).single();
    }

    @Test
    void twoDamagedReturnsRefundedAtTheSameMomentGiveTheDeliveryBackOnce() throws Exception {
        List<String> skus = shoe("30.00", 0, 0, 3); // the third pair is kept, so the order still has money left
        Browser customer = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.signUp(customer, jdbc, email);
        String number = buy(customer, skus.get(2), email, 3);
        deliver(number, 1);
        Browser manager = staff("ORDER_MANAGER");
        List<String> returns = new java.util.ArrayList<>();
        List<String> bodies = new java.util.ArrayList<>();
        for (int i = 0; i < 2; i++) {
            String rn = send(customer, "/api/v1/account/orders/" + number + "/returns",
                    request("RETURN", "MAIL", "DAMAGED", itemId(number), 1, null), 201).get("returnNumber").asString();
            long item = send(manager, "/api/v1/admin/returns/" + rn + "/approve", null, 200).get("items").get(0).get("id").asLong();
            JsonNode received = send(manager, "/api/v1/admin/returns/" + rn + "/receive", """
                    {"locationId":%d,"items":[{"returnItemId":%d,"condition":"NOT_SELLABLE"}]}""".formatted(warehouse(), item), 200);
            returns.add(rn);
            bodies.add("{\"items\":[{\"returnItemId\":%d,\"amount\":%s}]}".formatted(item,
                    received.get("items").get(0).get("maxRefund").decimalValue().toPlainString()));
        }
        Browser second = staff("ORDER_MANAGER");
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var running = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            // Both refunds arrive while the order is locked, so both have started before either can finish.
            tx.executeWithoutResult(t -> {
                jdbc.sql("SELECT id FROM customer_order WHERE order_number = :n FOR UPDATE").param("n", number).query(Long.class).single();
                for (int i = 0; i < 2; i++) {
                    Browser who = i == 0 ? manager : second;
                    String path = "/api/v1/admin/returns/" + returns.get(i) + "/refund";
                    String body = bodies.get(i);
                    running.add(pool.submit(() -> who.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body)).andReturn()));
                }
                try {
                    Thread.sleep(1500);
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            });
            for (var f : running) {
                f.get(20, java.util.concurrent.TimeUnit.SECONDS);
            }
        }
        assertThat(jdbc.sql("""
                        SELECT count(*) FROM return_request r JOIN customer_order o ON o.id = r.order_id
                        WHERE o.order_number = :n AND r.delivery_refunded""").param("n", number).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void anExchangeOfTwoSizesForTheSameNewSizeCanBeReceivedWhenOneIsRefused() throws Exception {
        List<String> skus = shoe("120.00", 2, 1, 3);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.signUp(customer, jdbc, email);
        customer.perform(post("/api/v1/cart/items").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"%s\",\"quantity\":2}".formatted(skus.get(0)))).andExpect(status().isOk());
        String number = buy(customer, skus.get(1), email, 1);
        deliver(number, 1);
        String rn = send(customer, "/api/v1/account/orders/" + number + "/returns", """
                {"type":"EXCHANGE","method":"MAIL","reason":"TOO_SMALL","items":[
                 {"orderItemId":%d,"quantity":2,"exchangeSku":"%s"},{"orderItemId":%d,"quantity":1,"exchangeSku":"%s"}]}"""
                .formatted(itemId(number, skus.get(0)), skus.get(2), itemId(number, skus.get(1)), skus.get(2)), 201)
                .get("returnNumber").asString();
        Browser manager = staff("ORDER_MANAGER");
        JsonNode approved = send(manager, "/api/v1/admin/returns/" + rn + "/approve", null, 200);
        assertThat(onHand(skus.get(2))).isZero();
        long two = 0;
        long one = 0;
        for (JsonNode item : approved.get("items")) {
            if (item.get("quantity").asInt() == 2) {
                two = item.get("id").asLong();
            } else {
                one = item.get("id").asLong();
            }
        }
        JsonNode done = send(manager, "/api/v1/admin/returns/" + rn + "/receive", """
                {"locationId":%d,"items":[{"returnItemId":%d,"condition":"REFUSED","note":"Worn outdoors"},
                 {"returnItemId":%d,"condition":"SELLABLE"}]}""".formatted(warehouse(), two, one), 200);
        assertThat(done.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(onHand(skus.get(2))).isEqualTo(2);
        assertThat(jdbc.sql("SELECT string_agg((oi.quantity - oi.cancelled_quantity)::TEXT, ',' ORDER BY oi.id) FROM order_item oi JOIN customer_order o ON o.id = oi.order_id WHERE o.order_number = :n")
                .param("n", approved.get("replacementOrderNumber").asString()).query(String.class).single()).isEqualTo("0,1");
    }
}
