package com.blockandsole.order;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.auth.AuthTestSupport;
import com.blockandsole.catalog.CatalogueFixtures;
import com.blockandsole.notification.OutboxSender;
import com.blockandsole.order.OrderTestSupport.Shoe;
import com.blockandsole.payment.FakePaymentProvider;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Staff order handling (Phase 9): pick, pack, split shipments, pickup queue, cancel, refunds, notes. */
@IntegrationTest
@Import(CatalogueFixtures.class)
class OrderAdminTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired CatalogueFixtures fx;
    @Autowired ObjectMapper json;
    @Autowired FakePaymentProvider provider;
    @Autowired OutboxSender outbox;

    @BeforeEach
    void setUp() {
        provider.reset();
    }

    /** A paid order of {@code quantity} pairs; {@code storeId} makes it a pickup order. */
    private String buy(Browser b, String sku, String email, int quantity, Long storeId) throws Exception {
        b.perform(post("/api/v1/cart/items").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"%s\",\"quantity\":%d}".formatted(sku, quantity))).andExpect(status().isOk());
        String request = storeId == null ? OrderTestSupport.ONTARIO.formatted(email)
                : """
                {"email":"%s","firstName":"Sam","lastName":"Lee","delivery":"PICKUP","storeId":%d}""".formatted(email, storeId);
        String body = b.perform(post("/api/v1/checkout").header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String number = json.readTree(body).get("orderNumber").asString();
        mvc.perform(post("/api/v1/payments/stripe/webhook").contentType(MediaType.APPLICATION_JSON)
                        .header("Stripe-Signature", FakePaymentProvider.SIGNATURE)
                        .content(FakePaymentProvider.event("evt_" + number, "payment_intent.succeeded", "pi_" + number)))
                .andExpect(status().isOk());
        return number;
    }

    private long store(String code) {
        return jdbc.sql("""
                        INSERT INTO location (code, name, type, ships_online, city, province)
                        VALUES (:c, :n, 'STORE', FALSE, 'Toronto', 'ON') RETURNING id""")
                .param("c", code).param("n", "Store " + code).query(Long.class).single();
    }

    private static String code() {
        return "ST-T" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }

    private Browser staff(String role) throws Exception {
        Browser b = new Browser(mvc);
        AuthTestSupport.signInStaff(b, jdbc, newEmail(), role);
        return b;
    }

    private Browser storeStaff(long storeId) throws Exception {
        Browser b = new Browser(mvc);
        String email = newEmail();
        long id = AuthTestSupport.signInStaff(b, jdbc, email, "STAFF");
        jdbc.sql("UPDATE app_user SET assigned_location_id = :s WHERE id = :id").param("s", storeId).param("id", id).update();
        return b;
    }

    private JsonNode act(Browser b, String path, String body, int expected) throws Exception {
        var request = post("/api/v1/admin/orders/" + path).contentType(MediaType.APPLICATION_JSON).content(body == null ? "{}" : body);
        String text = b.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return json.readTree(text);
    }

    private long itemId(String number) {
        return jdbc.sql("SELECT oi.id FROM order_item oi JOIN customer_order o ON o.id = oi.order_id WHERE o.order_number = :n")
                .param("n", number).query(Long.class).single();
    }

    private int emails(String email, String subjectPart) {
        return jdbc.sql("SELECT count(*) FROM outbox_message WHERE recipient = :e AND subject LIKE :s")
                .param("e", email).param("s", "%" + subjectPart + "%").query(Integer.class).single();
    }

    @Test
    void anOrderIsPickedPackedShippedInTwoBoxesAndDelivered() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "90.00", 5);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.signUp(customer, jdbc, email);
        String number = buy(customer, shoe.sku(), email, 2, null);
        Browser manager = staff("ORDER_MANAGER");
        long item = itemId(number);

        manager.perform(get("/api/v1/admin/orders").param("q", number)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].orderNumber").value(number))
                .andExpect(jsonPath("$.items[0].itemCount").value(2));
        manager.perform(get("/api/v1/admin/orders/" + number)).andExpect(status().isOk())
                .andExpect(jsonPath("$.actions.start").value(true))
                .andExpect(jsonPath("$.actions.ship").value(false));

        // Steps only in order.
        String box = """
                {"carrier":"CANADA_POST","trackingNumber":"%s","items":[{"itemId":%d,"quantity":%d}]}""";
        assertThat(act(manager, number + "/shipments", box.formatted("CP1234", item, 1), 409).get("code").asString())
                .isEqualTo("ORDER_STATE");
        assertThat(act(manager, number + "/pack", null, 409).get("code").asString()).isEqualTo("ORDER_STATE");
        assertThat(act(manager, number + "/start", null, 200).get("status").asString()).isEqualTo("PROCESSING");
        assertThat(act(manager, number + "/pack", null, 200).get("status").asString()).isEqualTo("PACKED");

        // First box: one pair. The order stays packed and the customer gets the tracking link.
        JsonNode first = act(manager, number + "/shipments", box.formatted("cp-0001", item, 1), 201);
        assertThat(first.get("status").asString()).isEqualTo("PACKED");
        assertThat(first.at("/items/0/shipped").asInt()).isEqualTo(1);
        assertThat(first.at("/shipments/0/trackingNumber").asString()).isEqualTo("CP-0001");
        assertThat(first.at("/shipments/0/trackingUrl").asString()).startsWith("https://www.canadapost");
        assertThat(emails(email, number + " has shipped")).isEqualTo(1);

        // More than is left is refused; an OTHER carrier needs its own https link.
        JsonNode tooMany = act(manager, number + "/shipments", box.formatted("CP1235", item, 2), 400);
        assertThat(tooMany.at("/errors/0/field").asString()).isEqualTo("items[0].quantity");
        assertThat(act(manager, number + "/shipments", """
                {"carrier":"OTHER","trackingNumber":"X12345","items":[{"itemId":%d,"quantity":1}]}""".formatted(item), 400)
                .at("/errors/0/field").asString()).isEqualTo("trackingUrl");

        JsonNode second = act(manager, number + "/shipments", box.formatted("CP0002", item, 1), 201);
        assertThat(second.get("status").asString()).isEqualTo("SHIPPED");
        assertThat(second.at("/actions/ship").asBoolean()).isFalse();
        long box1 = second.at("/shipments/0/id").asLong();
        long box2 = second.at("/shipments/1/id").asLong();

        String out = "{\"status\":\"OUT_FOR_DELIVERY\"}";
        String delivered = "{\"status\":\"DELIVERED\"}";
        assertThat(act(manager, number + "/shipments/" + box1 + "/status", out, 200).get("status").asString())
                .isEqualTo("OUT_FOR_DELIVERY");
        assertThat(act(manager, number + "/shipments/" + box1 + "/status", delivered, 200).get("status").asString())
                .isEqualTo("OUT_FOR_DELIVERY");
        assertThat(emails(email, "was delivered")).isZero();
        assertThat(act(manager, number + "/shipments/" + box2 + "/status", delivered, 200).get("status").asString())
                .isEqualTo("DELIVERED");
        assertThat(emails(email, number + " was delivered")).isEqualTo(1);
        assertThat(act(manager, number + "/shipments/" + box2 + "/status", delivered, 409).get("code").asString())
                .isEqualTo("ORDER_STATE");

        // Every step is in the history with who did it, and in the audit log.
        assertThat(jdbc.sql("""
                        SELECT count(*) FROM order_status_history h JOIN customer_order o ON o.id = h.order_id
                        WHERE o.order_number = :n AND h.field = 'ORDER' AND h.user_id IS NOT NULL""")
                .param("n", number).query(Integer.class).single()).isEqualTo(5);
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE entity_type = 'order' AND entity_id = :n")
                .param("n", number).query(Integer.class).single()).isEqualTo(7);

        // The customer's own order page shows both boxes.
        customer.perform(get("/api/v1/account/orders/" + number)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELIVERED"))
                .andExpect(jsonPath("$.shipments.length()").value(2));

        // The packing slip lists the item without prices.
        byte[] pdf = manager.perform(get("/api/v1/admin/orders/" + number + "/packing-slip")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            String text = new PDFTextStripper().getText(doc);
            assertThat(text).contains("PACKING SLIP", number, shoe.sku()).doesNotContain("$");
        }
    }

    @Test
    void storeStaffPrepareOnlyTheirOwnStoresPickupOrders() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "70.00", 6);
        long mine = store(code());
        long other = store(code());
        String email = newEmail();
        String ours = buy(new Browser(mvc), shoe.sku(), email, 1, mine);
        String theirs = buy(new Browser(mvc), shoe.sku(), newEmail(), 1, other);
        String shipped = buy(new Browser(mvc), shoe.sku(), newEmail(), 1, null);
        Browser clerk = storeStaff(mine);

        clerk.perform(get("/api/v1/admin/orders").param("pageSize", "100")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].orderNumber").value(hasItem(ours)))
                .andExpect(jsonPath("$.items[*].orderNumber").value(not(hasItem(theirs))))
                .andExpect(jsonPath("$.items[*].orderNumber").value(not(hasItem(shipped))));
        clerk.perform(get("/api/v1/admin/orders/queue")).andExpect(status().isOk())
                .andExpect(jsonPath("$.toPick").value(1)).andExpect(jsonPath("$.toShip").value(0));
        clerk.perform(get("/api/v1/admin/orders/" + theirs)).andExpect(status().isNotFound());
        clerk.perform(get("/api/v1/admin/orders/" + shipped)).andExpect(status().isNotFound());
        clerk.perform(get("/api/v1/admin/orders/" + ours)).andExpect(status().isOk())
                .andExpect(jsonPath("$.actions.start").value(true))
                .andExpect(jsonPath("$.actions.cancel").value(false))
                .andExpect(jsonPath("$.actions.refund").value(false));

        act(clerk, ours + "/start", null, 200);
        act(clerk, ours + "/pack", null, 200);
        assertThat(act(clerk, ours + "/ready", null, 200).get("status").asString()).isEqualTo("READY_FOR_PICKUP");
        assertThat(emails(email, ours + " is ready for pickup")).isEqualTo(1);
        assertThat(act(clerk, ours + "/collect", "{\"identityChecked\":false}", 400).get("code").asString())
                .isEqualTo("VALIDATION_FAILED");
        assertThat(act(clerk, ours + "/collect", "{\"identityChecked\":true}", 200).get("status").asString())
                .isEqualTo("COLLECTED");

        // No shipping, cancelling or refunds for store staff, and nothing for another store's order.
        act(clerk, ours + "/cancel", "{\"reason\":\"Customer asked\"}", 403);
        act(clerk, ours + "/refunds", "{\"amount\":5.00,\"refundedSoFar\":0,\"reason\":\"GOODWILL\"}", 403);
        act(clerk, theirs + "/start", null, 404);
        clerk.perform(post("/api/v1/admin/orders/" + theirs + "/notes").contentType(MediaType.APPLICATION_JSON)
                .content("{\"body\":\"Hello\"}")).andExpect(status().isNotFound());
        assertThat(act(clerk, ours + "/notes", "{\"body\":\"Picked up by her brother, ID checked\"}", 201)
                .at("/notes/0/body").asString()).isEqualTo("Picked up by her brother, ID checked");

        // Store staff without a store see no orders; customers have no access at all.
        Browser noStore = staff("STAFF");
        noStore.perform(get("/api/v1/admin/orders")).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        Browser shopper = new Browser(mvc);
        AuthTestSupport.signUp(shopper, jdbc, newEmail());
        shopper.perform(get("/api/v1/admin/orders")).andExpect(status().isForbidden());
    }

    @Test
    void storeStaffLookUpStockForTheirOwnStoreOnly() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "70.00", 6);
        long mine = store(code());
        long variant = jdbc.sql("SELECT id FROM product_variant WHERE sku = :s").param("s", shoe.sku()).query(Long.class).single();
        jdbc.sql("INSERT INTO inventory (variant_id, location_id, on_hand) VALUES (:v, :l, 2)")
                .param("v", variant).param("l", mine).update();
        Browser clerk = storeStaff(mine);

        clerk.perform(get("/api/v1/admin/inventory").param("q", shoe.sku())).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].levels.length()").value(1))
                .andExpect(jsonPath("$.items[0].levels[0].locationId").value(mine))
                .andExpect(jsonPath("$.items[0].onHand").value(2));
        clerk.perform(get("/api/v1/admin/inventory/report")).andExpect(status().isOk())
                .andExpect(jsonPath("$.locations.length()").value(1));
        clerk.perform(get("/api/v1/admin/inventory/locations")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        clerk.perform(get("/api/v1/admin/inventory/export.csv")).andExpect(status().isForbidden());

        Browser manager = staff("INVENTORY_MANAGER");
        manager.perform(get("/api/v1/admin/inventory").param("q", shoe.sku())).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].onHand").value(8));
    }

    @Test
    void staffCancelWithAReasonTheCustomerReads() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "60.00", 4);
        String email = newEmail();
        String number = buy(new Browser(mvc), shoe.sku(), email, 1, null);
        Browser manager = staff("ORDER_MANAGER");

        assertThat(act(manager, number + "/cancel", "{\"reason\":\"no\"}", 400).get("code").asString()).isEqualTo("VALIDATION_FAILED");
        JsonNode cancelled = act(manager, number + "/cancel", "{\"reason\":\"The last pair was damaged in the warehouse.\"}", 200);
        assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
        assertThat(cancelled.get("paymentStatus").asString()).isEqualTo("REFUNDED");
        assertThat(cancelled.get("refundedTotal").decimalValue()).isEqualByComparingTo(cancelled.get("total").decimalValue());
        String body = jdbc.sql("SELECT body_text FROM outbox_message WHERE recipient = :e AND subject LIKE '%cancelled'")
                .param("e", email).query(String.class).single();
        assertThat(body).contains("The last pair was damaged in the warehouse.").doesNotContain("as you asked");

        String packed = buy(new Browser(mvc), shoe.sku(), newEmail(), 1, null);
        act(manager, packed + "/start", null, 200);
        act(manager, packed + "/pack", null, 200);
        assertThat(act(manager, packed + "/cancel", "{\"reason\":\"Changed our mind\"}", 409).get("code").asString())
                .isEqualTo("ORDER_NOT_CANCELLABLE");
    }

    @Test
    void refundsArePartialOrFullAndNeverMoreThanWasPaid() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "100.00", 4);
        String email = newEmail();
        String number = buy(new Browser(mvc), shoe.sku(), email, 1, null);
        BigDecimal total = jdbc.sql("SELECT total FROM customer_order WHERE order_number = :n").param("n", number)
                .query(BigDecimal.class).single();
        Browser manager = staff("ORDER_MANAGER");

        JsonNode partial = act(manager, number + "/refunds", """
                {"amount":10.00,"refundedSoFar":0,"reason":"PRICE_ADJUSTMENT","note":"Price dropped the next day","items":[{"itemId":%d,"quantity":1}]}"""
                .formatted(itemId(number)), 201);
        assertThat(partial.get("paymentStatus").asString()).isEqualTo("PARTIALLY_REFUNDED");
        assertThat(partial.get("refundable").decimalValue()).isEqualByComparingTo(total.subtract(new BigDecimal("10.00")));
        assertThat(partial.at("/refunds/0/status").asString()).isEqualTo("PENDING");
        assertThat(emails(email, "We've refunded $10.00")).isEqualTo(1);
        assertThat(act(manager, number + "/refunds", "{\"amount\":5.00,\"refundedSoFar\":10.00,\"reason\":\"GOODWILL\"}", 201)
                .get("paymentStatus").asString()).isEqualTo("PARTIALLY_REFUNDED");

        // More than what is left is refused; then the rest, which completes the refund.
        BigDecimal left = total.subtract(new BigDecimal("15.00"));
        JsonNode tooMuch = act(manager, number + "/refunds",
                "{\"amount\":%s,\"refundedSoFar\":15.00,\"reason\":\"GOODWILL\"}".formatted(left.add(new BigDecimal("0.01"))), 400);
        assertThat(tooMuch.at("/errors/0/field").asString()).isEqualTo("amount");
        assertThat(act(manager, number + "/refunds", "{\"amount\":%s,\"refundedSoFar\":15.00,\"reason\":\"DAMAGED\"}".formatted(left), 201)
                .get("paymentStatus").asString()).isEqualTo("REFUNDED");
        assertThat(act(manager, number + "/refunds", "{\"amount\":1.00,\"refundedSoFar\":%s,\"reason\":\"GOODWILL\"}".formatted(total), 409).get("code").asString())
                .isEqualTo("ORDER_STATE");
        // Refunds never change stock (items coming back are returns, Phase 11).
        assertThat(jdbc.sql("SELECT count(*) FROM stock_movement WHERE reference = :n AND reason = 'CANCELLED'")
                .param("n", number).query(Integer.class).single()).isZero();

        // The outbox sends each refund once, with its own idempotency key; a provider failure is retried.
        // Emails are not under test here: mark them sent so the sender only does provider work.
        jdbc.sql("UPDATE outbox_message SET status = 'SENT' WHERE status = 'PENDING' AND kind = 'EMAIL'").update();
        // Work left by other tests would fill the sender's batch: move it out of the way.
        jdbc.sql("UPDATE outbox_message SET next_attempt_at = now() + interval '1 day' WHERE status = 'PENDING' AND NOT (kind = 'REFUND' AND subject = :n)")
                .param("n", number).update();
        provider.failRefunds = true;
        outbox.sendDue();
        assertThat(provider.partialRefunds).isEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM refund r JOIN customer_order o ON o.id = r.order_id WHERE o.order_number = :n AND r.status = 'PENDING'")
                .param("n", number).query(Integer.class).single()).isEqualTo(3);
        provider.failRefunds = false;
        // A minute back: the sender compares with the app clock, which may trail the database clock.
        jdbc.sql("UPDATE outbox_message SET next_attempt_at = now() - interval '1 minute', claimed_until = NULL WHERE kind = 'REFUND' AND subject = :n AND status = 'PENDING'")
                .param("n", number).update();
        outbox.sendDue();
        assertThat(provider.partialRefunds.stream().filter(r -> r.startsWith("pi_" + number + " ")).toList())
                .hasSize(3).extracting(r -> r.split(" ")[2]).doesNotHaveDuplicates();
        assertThat(jdbc.sql("SELECT count(*) FROM refund r JOIN customer_order o ON o.id = r.order_id WHERE o.order_number = :n AND r.status = 'SUCCEEDED'")
                .param("n", number).query(Integer.class).single()).isEqualTo(3);

        // The invoice shows what was refunded.
        byte[] pdf = manager.perform(get("/api/v1/admin/orders/" + number + "/invoice")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            assertThat(new PDFTextStripper().getText(doc)).contains("Refunded", "-$" + total.setScale(2).toPlainString());
        }

        // Only refund.issue may refund.
        Browser keeper = staff("INVENTORY_MANAGER");
        keeper.perform(post("/api/v1/admin/orders/" + number + "/refunds").contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":1.00,\"refundedSoFar\":0,\"reason\":\"GOODWILL\"}")).andExpect(status().isForbidden());
    }

    @Test
    void twoRefundsAtOnceCannotGiveBackMoreThanWasPaid() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "100.00", 4);
        String number = buy(new Browser(mvc), shoe.sku(), newEmail(), 1, null);
        BigDecimal total = jdbc.sql("SELECT total FROM customer_order WHERE order_number = :n").param("n", number)
                .query(BigDecimal.class).single();
        String amount = total.multiply(new BigDecimal("0.6")).setScale(2, java.math.RoundingMode.DOWN).toPlainString();
        Browser one = staff("ORDER_MANAGER");
        Browser two = staff("ORDER_MANAGER");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (Browser b : List.of(one, two)) {
                Callable<Integer> call = () -> b.perform(post("/api/v1/admin/orders/" + number + "/refunds")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"amount\":%s,\"refundedSoFar\":0,\"reason\":\"GOODWILL\"}".formatted(amount)))
                        .andReturn().getResponse().getStatus();
                results.add(pool.submit(call));
            }
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> r : results) {
                statuses.add(r.get());
            }
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.sql("SELECT refunded_total FROM customer_order WHERE order_number = :n").param("n", number)
                .query(BigDecimal.class).single()).isEqualByComparingTo(amount);
    }

    private JsonNode refund(Browser b, String number, String amount, String soFar, Integer units, int expected) throws Exception {
        return act(b, number + "/refunds", "{\"amount\":%s,\"reason\":\"DAMAGED\",\"refundedSoFar\":%s%s}".formatted(amount, soFar,
                units == null ? "" : ",\"items\":[{\"itemId\":%d,\"quantity\":%d}]".formatted(itemId(number), units)), expected);
    }

    private JsonNode cancelUnits(Browser b, String number, int units) throws Exception {
        return act(b, number + "/cancel-items", "{\"items\":[{\"itemId\":%d,\"quantity\":%d}],\"reason\":\"Damaged in the warehouse\"}"
                .formatted(itemId(number), units), 200);
    }

    @Test
    void theSameRefundSentAgainIsRefused() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "100.00", 4);
        String number = buy(new Browser(mvc), shoe.sku(), newEmail(), 1, null);
        Browser manager = staff("ORDER_MANAGER");
        refund(manager, number, "20.00", "0", null, 201);
        JsonNode again = refund(manager, number, "20.00", "0", null, 409);
        assertThat(again.get("code").asString()).isEqualTo("STALE_VERSION");
        assertThat(again.get("detail").asString()).contains("$20.00");
        // Without saying what was refunded so far there is no protection, so that is refused too.
        act(manager, number + "/refunds", "{\"amount\":20.00,\"reason\":\"DAMAGED\"}", 400);
        assertThat(refund(manager, number, "20.00", "20.00", null, 201).get("refundedTotal").decimalValue()).isEqualByComparingTo("40");
    }

    @Test
    void cancellingAnItemStaffAlreadyRefundedDoesNotRefundItTwice() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "100.00", 9);
        Browser manager = staff("ORDER_MANAGER");
        // Two pairs, $113.00 each with tax. One is refunded by hand, then cancelled: nothing more for that one.
        String number = buy(new Browser(mvc), shoe.sku(), newEmail(), 2, null);
        refund(manager, number, "113.00", "0", 1, 201);
        assertThat(cancelUnits(manager, number, 1).get("refundedTotal").decimalValue()).isEqualByComparingTo("113.00");
        assertThat(cancelUnits(manager, number, 1).get("refundedTotal").decimalValue()).isEqualByComparingTo("226.00");

        // $10 off each of three pairs: a cancelled pair gives back its $103.00, and only its own $10 comes off.
        String three = buy(new Browser(mvc), shoe.sku(), newEmail(), 3, null);
        refund(manager, three, "30.00", "0", 3, 201);
        assertThat(cancelUnits(manager, three, 1).get("refundedTotal").decimalValue()).isEqualByComparingTo("133.00");
        assertThat(cancelUnits(manager, three, 1).get("refundedTotal").decimalValue()).isEqualByComparingTo("236.00");
    }

    @Test
    void cancelledUnitsCannotBeChosenForARefund() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "100.00", 4);
        String number = buy(new Browser(mvc), shoe.sku(), newEmail(), 2, null);
        Browser manager = staff("ORDER_MANAGER");
        cancelUnits(manager, number, 1);
        assertThat(refund(manager, number, "50.00", "113.00", 2, 400).at("/errors/0/field").asString()).isEqualTo("items");
        refund(manager, number, "50.00", "113.00", 1, 201);
    }

    @Test
    void aRefundThatFailedForGoodIsShownAndCanBeSentAgain() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "100.00", 4);
        Browser admin = staff("ADMIN");
        Browser manager = staff("ORDER_MANAGER");
        String part = buy(new Browser(mvc), shoe.sku(), newEmail(), 1, null);
        String whole = buy(new Browser(mvc), shoe.sku(), newEmail(), 1, null);
        refund(manager, part, "20.00", "0", null, 201);
        act(manager, whole + "/cancel", "{\"reason\":\"Damaged in the warehouse\"}", 200);
        long partId = json.readTree(manager.perform(get("/api/v1/admin/orders/" + part)).andReturn().getResponse()
                .getContentAsString()).at("/refunds/0/id").asLong();
        // Still being tried: there is nothing to send again.
        assertThat(act(manager, part + "/refunds/" + partId + "/retry", null, 409).get("code").asString()).isEqualTo("ORDER_STATE");
        for (String number : List.of(part, whole)) {
            jdbc.sql("UPDATE outbox_message SET status = 'FAILED', attempts = 8, last_error = 'Card network down' WHERE kind <> 'EMAIL' AND subject = :n")
                    .param("n", number).update();
            manager.perform(get("/api/v1/admin/orders/" + number)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.refunds[0].status").value("FAILED"));
            admin.perform(get("/api/v1/admin/settings")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.integrations.refundsFailed").value(org.hamcrest.Matchers.greaterThan(0)))
                    .andExpect(jsonPath("$.integrations.refundsFailedOrders").value(hasItem(number)));
            long id = json.readTree(manager.perform(get("/api/v1/admin/orders/" + number)).andReturn().getResponse()
                    .getContentAsString()).at("/refunds/0/id").asLong();
            act(staff("INVENTORY_MANAGER"), number + "/refunds/" + id + "/retry", null, 403);
            assertThat(act(manager, number + "/refunds/" + id + "/retry", null, 200).at("/refunds/0/status").asString()).isEqualTo("PENDING");
            assertThat(jdbc.sql("SELECT status || ' ' || attempts FROM outbox_message WHERE kind <> 'EMAIL' AND subject = :n")
                    .param("n", number).query(String.class).single()).isEqualTo("PENDING 0");
            assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE action = 'order.refund-retry' AND entity_id = :n")
                    .param("n", number).query(Integer.class).single()).isEqualTo(1);
        }
        // Another order's refund cannot be reached through this one.
        act(manager, whole + "/refunds/" + partId + "/retry", null, 409);
        jdbc.sql("UPDATE outbox_message SET next_attempt_at = now() + interval '1 day' WHERE status = 'PENDING'").update();
        jdbc.sql("UPDATE outbox_message SET next_attempt_at = now() - interval '1 minute' WHERE status = 'PENDING' AND kind <> 'EMAIL' AND subject IN (:n)")
                .param("n", List.of(part, whole)).update();
        assertThat(outbox.sendDue()).isEqualTo(2);
        assertThat(provider.refunded).containsExactly("pi_" + whole);
        assertThat(provider.partialRefunds).hasSize(1);
    }

    private void sendTasks(String number, int expected) {
        jdbc.sql("UPDATE outbox_message SET next_attempt_at = now() + interval '1 day' WHERE status = 'PENDING'").update();
        jdbc.sql("UPDATE outbox_message SET next_attempt_at = now() - interval '1 minute' WHERE status = 'PENDING' AND kind <> 'EMAIL' AND subject = :n")
                .param("n", number).update();
        assertThat(outbox.sendDue()).isEqualTo(expected);
    }

    @Test
    void cancellingWhileAPartialRefundWaitsSendsEachItsOwnAmount() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "100.00", 4);
        String number = buy(new Browser(mvc), shoe.sku(), newEmail(), 1, null);
        Browser manager = staff("ORDER_MANAGER");
        refund(manager, number, "20.00", "0", null, 201);
        act(manager, number + "/cancel", "{\"reason\":\"Damaged in the warehouse\"}", 200);
        sendTasks(number, 2);
        // "Everything that is left" would overtake the $20.00 and make it fail for good.
        assertThat(provider.refunded).isEmpty();
        assertThat(provider.partialRefunds).hasSize(2)
                .anyMatch(r -> r.startsWith("pi_" + number + " 20.00 ")).anyMatch(r -> r.startsWith("pi_" + number + " 93.00 "));
        assertThat(jdbc.sql("""
                        SELECT string_agg(DISTINCT r.status, ',') || '/' || max(p.status) FROM refund r JOIN customer_order o ON o.id = r.order_id
                        JOIN payment p ON p.order_id = o.id WHERE o.order_number = :n""")
                .param("n", number).query(String.class).single()).isEqualTo("SUCCEEDED/REFUNDED");
    }

    @Test
    void cancellingAnOrderAlreadyRefundedInFullSaysSo() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "100.00", 4);
        String email = newEmail();
        String number = buy(new Browser(mvc), shoe.sku(), email, 1, null);
        Browser manager = staff("ORDER_MANAGER");
        refund(manager, number, "113.00", "0", null, 201);
        act(manager, number + "/cancel", "{\"reason\":\"Damaged in the warehouse\"}", 200);
        assertThat(jdbc.sql("SELECT body_text FROM outbox_message WHERE recipient = :e AND subject LIKE '%cancelled'")
                .param("e", email).query(String.class).single()).contains("already refunded").doesNotContain("Nothing was charged");
    }

    @Test
    void storeStaffSeeOnlyTheirOwnStoreInTheStockReport() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "70.00", 6); // two more sizes are sold out everywhere
        long mine = store(code());
        Browser clerk = storeStaff(mine);
        clerk.perform(get("/api/v1/admin/inventory/report")).andExpect(status().isOk())
                .andExpect(jsonPath("$.alerts.low").value(0)).andExpect(jsonPath("$.alerts.out").value(0))
                .andExpect(jsonPath("$.inTransit").value(0)).andExpect(jsonPath("$.onOrder").value(0));
        jdbc.sql("INSERT INTO inventory (variant_id, location_id, on_hand) SELECT id, :l, 1 FROM product_variant WHERE sku = :s")
                .param("s", shoe.sku()).param("l", mine).update();
        clerk.perform(get("/api/v1/admin/inventory/alerts")).andExpect(status().isOk())
                .andExpect(jsonPath("$.low").value(1)).andExpect(jsonPath("$.out").value(0));
    }
}
