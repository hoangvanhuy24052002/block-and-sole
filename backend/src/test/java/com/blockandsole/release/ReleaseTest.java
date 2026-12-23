package com.blockandsole.release;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.auth.AuthTestSupport;
import com.blockandsole.catalog.CatalogueFixtures;
import com.blockandsole.order.OrderTestSupport;
import com.blockandsole.order.OrderTestSupport.Shoe;
import com.blockandsole.payment.FakePaymentProvider;
import com.blockandsole.rewards.RewardsService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Releases (Phase 13a, D81–D86): sales open on the server clock in the bag, checkout and order placing; members
 * only; purchase limits by account, email and address, also under simultaneous checkouts; the Elite Collector
 * early window; offers leave releases out; "Notify me" emails; staff changes with audit and customer notices.
 */
@IntegrationTest
@Import(CatalogueFixtures.class)
class ReleaseTest {

    private static final String SAME_ADDRESS = """
            {"email":"%s","firstName":"Ari","lastName":"Moss","delivery":"STANDARD",
             "address":{"line1":"%s","city":"Toronto","province":"ON","postalCode":"M5V 2T6"}}""";

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired CatalogueFixtures fx;
    @Autowired ObjectMapper json;
    @Autowired FakePaymentProvider provider;
    @Autowired com.blockandsole.order.OrderService orders;
    @Autowired RewardsService rewards;
    @Autowired ReleaseAlertService alerts;
    @Autowired ReleaseService releases;

    @BeforeEach
    void setUp() {
        provider.reset();
    }

    // --- helpers -----------------------------------------------------------------------------------

    private JsonNode send(Browser b, MockHttpServletRequestBuilder request, String body, int expected) throws Exception {
        String text = b.perform(request.contentType(MediaType.APPLICATION_JSON).content(body == null ? "{}" : body))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return text.isEmpty() ? null : json.readTree(text);
    }

    private JsonNode read(Browser b, String path) throws Exception {
        return json.readTree(b.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private Browser admin() throws Exception {
        Browser b = new Browser(mvc);
        AuthTestSupport.signInStaff(b, jdbc, newEmail(), "ADMIN");
        return b;
    }

    private String styleCode(Shoe shoe) {
        return jdbc.sql("SELECT c.style_code FROM product_variant v JOIN colourway c ON c.id = v.colourway_id WHERE v.sku = :s")
                .param("s", shoe.sku()).query(String.class).single();
    }

    /** A release of the shoe's colour through the admin API, {@code minutes} from now. */
    private JsonNode release(Browser admin, Shoe shoe, long minutes, int limit, boolean membersOnly, Integer early)
            throws Exception {
        return send(admin, post("/api/v1/admin/releases"), """
                {"styleCode":"%s","releaseAt":"%s","purchaseLimit":%d,"membersOnly":%s,"earlyMinutes":%s}"""
                .formatted(styleCode(shoe), Instant.now().plus(minutes, ChronoUnit.MINUTES), limit, membersOnly, early), 201);
    }

    /** Moves a release's time (as if the clock had moved on). */
    private void moveTo(long releaseId, Instant at) {
        jdbc.sql("UPDATE product_release SET release_at = :at WHERE id = :id")
                .param("at", java.sql.Timestamp.from(at)).param("id", releaseId).update();
    }

    private JsonNode add(Browser b, String sku, int quantity, int expected) throws Exception {
        return send(b, post("/api/v1/cart/items"), "{\"sku\":\"%s\",\"quantity\":%d}".formatted(sku, quantity), expected);
    }

    private JsonNode checkout(Browser b, String body, int expected) throws Exception {
        return send(b, post("/api/v1/checkout").header("Idempotency-Key", UUID.randomUUID().toString()), body, expected);
    }

    private void pay(String number) throws Exception {
        mvc.perform(post("/api/v1/payments/stripe/webhook").contentType(MediaType.APPLICATION_JSON)
                        .header("Stripe-Signature", FakePaymentProvider.SIGNATURE)
                        .content(FakePaymentProvider.event("evt_" + number, "payment_intent.succeeded", "pi_" + number)))
                .andExpect(status().isOk());
    }

    private JsonNode colourRelease(Browser b, Shoe shoe) throws Exception {
        return read(b, "/api/v1/products/" + shoe.slug() + "/release").at("/releases/0");
    }

    // --- tests -------------------------------------------------------------------------------------

    @Test
    void salesOpenOnTheServerClockInTheBagAndAtCheckout() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "180.00", 10);
        Browser admin = admin();
        JsonNode r = release(admin, shoe, 60, 2, false, 0);
        long id = r.get("id").asLong();
        assertThat(r.get("status").asString()).isEqualTo("UPCOMING");

        Browser guest = new Browser(mvc);
        JsonNode refused = add(guest, shoe.sku(), 1, 409);
        assertThat(refused.get("code").asString()).isEqualTo("RELEASE_CLOSED");
        assertThat(refused.get("detail").asString()).startsWith("This release opens ");
        JsonNode panel = colourRelease(guest, shoe);
        assertThat(panel.get("status").asString()).isEqualTo("UPCOMING");
        assertThat(panel.get("canBuy").asBoolean()).isFalse();
        assertThat(panel.get("reason").asString()).isEqualTo("NOT_OPEN");

        // The clock passes the release time: the same request goes through.
        moveTo(id, Instant.now().minusSeconds(5));
        add(guest, shoe.sku(), 1, 200);
        assertThat(colourRelease(guest, shoe).get("status").asString()).isEqualTo("AVAILABLE");

        // Put back in the future while it sits in the bag: the bag stops checkout and placing refuses it.
        moveTo(id, Instant.now().plus(1, ChronoUnit.HOURS));
        JsonNode bag = read(guest, "/api/v1/cart");
        assertThat(bag.at("/items/0/state").asString()).isEqualTo("NOT_RELEASED");
        assertThat(bag.get("readyForCheckout").asBoolean()).isFalse();
        checkout(guest, OrderTestSupport.ONTARIO.formatted(newEmail()), 409);
    }

    @Test
    void aComingSoonProductOpensItselfWhenItsReleaseOpens() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "150.00", 5);
        jdbc.sql("UPDATE product SET status = 'COMING_SOON', release_at = now() + interval '2 days' WHERE id = :p")
                .param("p", shoe.productId()).update();
        Browser admin = admin();
        long id = release(admin, shoe, 60, 1, false, 0).get("id").asLong();
        Browser guest = new Browser(mvc);
        assertThat(add(guest, shoe.sku(), 1, 409).get("code").asString()).isEqualTo("RELEASE_CLOSED");

        moveTo(id, Instant.now().minusSeconds(1));
        add(guest, shoe.sku(), 1, 200);
        assertThat(jdbc.sql("SELECT status FROM product WHERE id = :p").param("p", shoe.productId())
                .query(String.class).single()).isEqualTo("ACTIVE");
        assertThat(releases.openDue()).as("safe to run again").isZero();
    }

    @Test
    void membersOnlyAndPurchaseLimitsByAccountEmailAndAddress() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "200.00", 10);
        Browser admin = admin();
        long id = release(admin, shoe, 60, 1, true, 0).get("id").asLong();
        moveTo(id, Instant.now().minusSeconds(5));

        assertThat(add(new Browser(mvc), shoe.sku(), 1, 403).get("code").asString()).isEqualTo("MEMBERS_ONLY");
        Browser unconfirmed = new Browser(mvc);
        AuthTestSupport.signUp(unconfirmed, jdbc, newEmail());
        assertThat(add(unconfirmed, shoe.sku(), 1, 403).get("code").asString()).isEqualTo("MEMBERS_ONLY");

        Browser first = new Browser(mvc);
        String firstEmail = newEmail();
        AuthTestSupport.signUpVerified(first, jdbc, firstEmail);
        assertThat(add(first, shoe.sku(), 2, 409).get("code").asString()).isEqualTo("PURCHASE_LIMIT");
        add(first, shoe.sku(), 1, 200);
        String number = checkout(first, SAME_ADDRESS.formatted(firstEmail, "88 Spadina Ave"), 200).get("orderNumber").asString();
        pay(number);
        JsonNode again = add(first, shoe.sku(), 1, 409);
        assertThat(again.get("code").asString()).isEqualTo("PURCHASE_LIMIT");
        assertThat(again.get("detail").asString()).contains("you already have 1");
        assertThat(colourRelease(first, shoe).get("reason").asString()).isEqualTo("OVER_LIMIT");

        // A second account shipping to the same street address is refused when the order is placed.
        Browser second = new Browser(mvc);
        String secondEmail = newEmail();
        AuthTestSupport.signUpVerified(second, jdbc, secondEmail);
        add(second, shoe.sku(), 1, 200);
        JsonNode sameAddress = checkout(second, SAME_ADDRESS.formatted(secondEmail, "88  spadina ave."), 409);
        assertThat(sameAddress.get("code").asString()).isEqualTo("PURCHASE_LIMIT");
        assertThat(jdbc.sql("SELECT count(*) FROM customer_order WHERE email = :e").param("e", secondEmail)
                .query(Integer.class).single()).as("nothing placed").isZero();
        // Another address is fine.
        checkout(second, SAME_ADDRESS.formatted(secondEmail, "1 Front St W"), 200);
    }

    @Test
    void twoCheckoutsAtOnceCannotPassTheLimit() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "160.00", 10);
        Browser admin = admin();
        long id = release(admin, shoe, 60, 1, true, 0).get("id").asLong();
        moveTo(id, Instant.now().minusSeconds(5));
        String street = "500 Race Rd " + UUID.randomUUID().toString().substring(0, 6);
        List<Browser> buyers = new ArrayList<>();
        List<String> emails = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Browser b = new Browser(mvc);
            String email = newEmail();
            AuthTestSupport.signUpVerified(b, jdbc, email);
            add(b, shoe.sku(), 1, 200);
            buyers.add(b);
            emails.add(email);
        }
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Browser b = buyers.get(i);
            String body = SAME_ADDRESS.formatted(emails.get(i), street);
            results.add(pool.submit(() -> {
                go.await();
                return b.perform(post("/api/v1/checkout").header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getStatus();
            }));
        }
        go.countDown();
        int ok = 0;
        int limited = 0;
        for (Future<Integer> f : results) {
            int s = f.get();
            ok += s == 200 ? 1 : 0;
            limited += s == 409 ? 1 : 0;
        }
        pool.shutdown();
        assertThat(ok).as("one order for the address").isEqualTo(1);
        assertThat(limited).isEqualTo(3);
        assertThat(jdbc.sql("SELECT COALESCE(SUM(quantity), 0) FROM release_purchase WHERE release_id = :r")
                .param("r", id).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void eliteCollectorsBuyInTheEarlyWindowAndOthersWait() throws Exception {
        // An Elite Collector: $1,300 delivered in the last 12 months.
        Shoe big = OrderTestSupport.shoe(fx, jdbc, "1300.00", 2);
        Browser elite = new Browser(mvc);
        String eliteEmail = newEmail();
        AuthTestSupport.signUpVerified(elite, jdbc, eliteEmail);
        String bought = OrderTestSupport.buy(mvc, elite, json, big.sku(), eliteEmail);
        jdbc.sql("UPDATE customer_order SET status = 'DELIVERED' WHERE order_number = :n").param("n", bought).update();
        rewards.orderCompleted(jdbc.sql("SELECT id FROM customer_order WHERE order_number = :n").param("n", bought)
                .query(Long.class).single());

        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "220.00", 5);
        Browser admin = admin();
        release(admin, shoe, 10, 1, true, 30);

        JsonNode panel = colourRelease(elite, shoe);
        assertThat(panel.get("earlyAccess").asBoolean()).isTrue();
        assertThat(panel.get("canBuy").asBoolean()).isTrue();
        assertThat(panel.get("status").asString()).as("everyone else still sees it upcoming").isEqualTo("UPCOMING");
        add(elite, shoe.sku(), 1, 200);

        Browser member = new Browser(mvc);
        AuthTestSupport.signUpVerified(member, jdbc, newEmail());
        assertThat(add(member, shoe.sku(), 1, 409).get("code").asString()).isEqualTo("RELEASE_CLOSED");
        assertThat(colourRelease(member, shoe).get("earlyAccess").asBoolean()).isFalse();
    }

    @Test
    void codesLeaveReleasesOutUnlessTheyIncludeThem() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "100.00", 5);
        Browser admin = admin();
        long id = release(admin, shoe, 60, 1, false, 0).get("id").asLong();
        moveTo(id, Instant.now().minusSeconds(5));
        String plain = "REL" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        String withReleases = "RELX" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        jdbc.sql("INSERT INTO coupon (code, description, type, value, active) VALUES (:c, 'Ten off', 'PERCENT', 10, TRUE)")
                .param("c", plain).update();
        jdbc.sql("""
                        INSERT INTO coupon (code, description, type, value, active, include_releases)
                        VALUES (:c, 'Ten off releases too', 'PERCENT', 10, TRUE, TRUE)""")
                .param("c", withReleases).update();
        Browser guest = new Browser(mvc);
        add(guest, shoe.sku(), 1, 200);
        assertThat(send(guest, put("/api/v1/cart/coupon"), "{\"code\":\"%s\"}".formatted(plain), 422)
                .get("code").asString()).isEqualTo("COUPON_REJECTED");
        JsonNode bag = send(guest, put("/api/v1/cart/coupon"), "{\"code\":\"%s\"}".formatted(withReleases), 200);
        assertThat(bag.get("discount").decimalValue()).isEqualByComparingTo("10.00");
    }

    @Test
    void notifyMeEmailsWhenTheReleaseOpensAndWhenASizeIsBack() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "140.00", 5);
        Browser admin = admin();
        long id = release(admin, shoe, 60, 1, false, 0).get("id").asLong();
        String code = styleCode(shoe);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.signUpVerified(customer, jdbc, email);

        assertThat(new Browser(mvc).perform(put("/api/v1/account/reminders/releases/" + code)
                .header("X-XSRF-TOKEN", "x")).andReturn().getResponse().getStatus()).as("guests can't").isIn(401, 403);
        send(customer, put("/api/v1/account/reminders/releases/" + code), null, 204);
        send(customer, put("/api/v1/account/reminders/releases/" + code), null, 204); // twice keeps one
        assertThat(colourRelease(customer, shoe).get("reminderSet").asBoolean()).isTrue();
        JsonNode list = read(customer, "/api/v1/account/reminders");
        assertThat(list.get("items").size()).isEqualTo(1);
        assertThat(list.at("/items/0/status").asString()).isEqualTo("UPCOMING");

        alerts.sendDue();
        assertThat(AuthTestSupport.subjects(jdbc, email)).noneMatch(s -> s.startsWith("Out now"));
        moveTo(id, Instant.now().minusSeconds(5));
        alerts.sendDue();
        assertThat(AuthTestSupport.subjects(jdbc, email)).filteredOn(s -> s.startsWith("Out now")).hasSize(1);
        alerts.sendDue();
        assertThat(AuthTestSupport.subjects(jdbc, email)).filteredOn(s -> s.startsWith("Out now")).as("once").hasSize(1);
        assertThat(read(customer, "/api/v1/account/reminders").get("items").size()).isZero();
        // Once it is out, there is nothing to remind about.
        send(customer, put("/api/v1/account/reminders/releases/" + code), null, 409);

        // Restock: only for a size that is sold out.
        String soldOut = jdbc.sql("""
                        SELECT v.sku FROM product_variant v JOIN colourway c ON c.id = v.colourway_id
                        WHERE c.style_code = :c ORDER BY v.size_sort LIMIT 1""")
                .param("c", code).query(String.class).single();
        send(customer, put("/api/v1/account/reminders/restock/" + shoe.sku()), null, 409);
        send(customer, put("/api/v1/account/reminders/restock/" + soldOut), null, 204);
        assertThat(read(customer, "/api/v1/products/" + shoe.slug() + "/release").get("restockAlerts").get(0).asString())
                .isEqualTo(soldOut);
        alerts.sendDue();
        assertThat(AuthTestSupport.subjects(jdbc, email)).noneMatch(s -> s.startsWith("Back in stock"));
        jdbc.sql("UPDATE inventory SET on_hand = 2 WHERE variant_id = (SELECT id FROM product_variant WHERE sku = :s)")
                .param("s", soldOut).update();
        alerts.sendDue();
        assertThat(AuthTestSupport.subjects(jdbc, email)).filteredOn(s -> s.startsWith("Back in stock")).hasSize(1);
    }

    @Test
    void staffManageReleasesWithAuditAndCustomersHearAboutChanges() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "190.00", 5);
        Browser admin = admin();
        send(admin, post("/api/v1/admin/releases"), """
                {"styleCode":"%s","releaseAt":"%s","purchaseLimit":1,"membersOnly":true}"""
                .formatted(styleCode(shoe), Instant.now().minus(1, ChronoUnit.HOURS)), 400);
        JsonNode r = release(admin, shoe, 120, 1, true, null);
        long id = r.get("id").asLong();
        assertThat(r.get("effectiveEarlyMinutes").asInt()).as("from the setting").isEqualTo(30);
        assertThat(send(admin, post("/api/v1/admin/releases"), """
                {"styleCode":"%s","releaseAt":"%s","purchaseLimit":1,"membersOnly":true}"""
                .formatted(styleCode(shoe), Instant.now().plus(1, ChronoUnit.DAYS)), 400).at("/errors/0/code").asString())
                .isEqualTo("TAKEN");
        assertThat(read(new Browser(mvc), "/api/v1/releases").get("items").toString()).contains(styleCode(shoe));

        Browser customer = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.signUpVerified(customer, jdbc, email);
        send(customer, put("/api/v1/account/reminders/releases/" + styleCode(shoe)), null, 204);
        assertThat(customer.perform(get("/api/v1/admin/releases")).andReturn().getResponse().getStatus()).isEqualTo(403);

        int version = r.get("version").asInt();
        JsonNode delayed = send(admin, post("/api/v1/admin/releases/" + id + "/delay"),
                "{\"note\":\"Shipping is late.\",\"version\":%d}".formatted(version), 200);
        assertThat(delayed.get("status").asString()).isEqualTo("DELAYED");
        assertThat(AuthTestSupport.subjects(jdbc, email)).anyMatch(s -> s.startsWith("Release delayed"));
        send(admin, put("/api/v1/admin/releases/" + id), """
                {"releaseAt":"%s","purchaseLimit":2,"membersOnly":true,"version":%d}"""
                .formatted(Instant.now().plus(3, ChronoUnit.DAYS), version), 409); // stale
        JsonNode rescheduled = send(admin, put("/api/v1/admin/releases/" + id), """
                {"releaseAt":"%s","purchaseLimit":2,"membersOnly":true,"version":%d}"""
                .formatted(Instant.now().plus(3, ChronoUnit.DAYS), delayed.get("version").asInt()), 200);
        assertThat(rescheduled.get("state").asString()).isEqualTo("SCHEDULED");
        assertThat(rescheduled.get("purchaseLimit").asInt()).isEqualTo(2);
        assertThat(AuthTestSupport.subjects(jdbc, email)).anyMatch(s -> s.startsWith("New release date"));

        JsonNode cancelled = send(admin, post("/api/v1/admin/releases/" + id + "/cancel"),
                "{\"note\":\"The factory run was stopped.\",\"version\":%d}".formatted(rescheduled.get("version").asInt()), 200);
        assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
        assertThat(AuthTestSupport.subjects(jdbc, email)).anyMatch(s -> s.startsWith("Release cancelled"));
        assertThat(colourRelease(customer, shoe).get("status").asString()).isEqualTo("CANCELLED");
        assertThat(add(customer, shoe.sku(), 1, 409).get("code").asString()).isEqualTo("RELEASE_CLOSED");

        List<String> actions = jdbc.sql("SELECT action FROM audit_log WHERE entity_type = 'release' AND entity_id = :id ORDER BY id")
                .param("id", String.valueOf(id)).query(String.class).list();
        assertThat(actions).containsExactly("release.create", "release.delay", "release.reschedule", "release.cancel");

        // A release nobody ordered from can be deleted.
        send(admin, delete("/api/v1/admin/releases/" + id).param("version", String.valueOf(cancelled.get("version").asInt())),
                null, 204);
        assertThat(jdbc.sql("SELECT count(*) FROM product_release WHERE id = :id").param("id", id)
                .query(Integer.class).single()).isZero();
    }

    @Test
    void anUnpaidOrderDoesNotCountAgainstTheSameCustomersNextTry() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "200.00", 3);
        JsonNode r = release(admin(), shoe, 60, 1, false, 0);
        moveTo(r.get("id").asLong(), Instant.now().minus(1, ChronoUnit.MINUTES));
        Browser buyer = new Browser(mvc);
        AuthTestSupport.signUpVerified(buyer, jdbc, newEmail());
        add(buyer, shoe.sku(), 1, 200);
        String body = OrderTestSupport.ONTARIO.formatted(newEmail());
        checkout(buyer, body, 200);
        assertThat(read(buyer, "/api/v1/cart").get("readyForCheckout").asBoolean()).isTrue();
        String second = checkout(buyer, body.replace("1 King St W", "99 Queen St W"), 200).get("orderNumber").asString();
        // Only the order they can still pay shows in their account.
        JsonNode mine = read(buyer, "/api/v1/account/orders");
        assertThat(mine.get("items")).hasSize(1);
        assertThat(mine.at("/items/0/orderNumber").asString()).isEqualTo(second);
        pay(second);
        // Paid now, so it counts.
        add(buyer, shoe.sku(), 1, 409);
    }

    /** The order's 15 minutes run out. */
    private void expireOrder(String number) {
        jdbc.sql("UPDATE customer_order SET expires_at = now() - interval '1 minute' WHERE order_number = :n").param("n", number).update();
        orders.expireDue();
    }

    private String orderState(String number) {
        return jdbc.sql("SELECT status || '/' || payment_status FROM customer_order WHERE order_number = :n").param("n", number)
                .query(String.class).single();
    }

    @Test
    void aLatePaymentCannotPassThePurchaseLimit() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "200.00", 5);
        long id = release(admin(), shoe, 60, 1, false, 0).get("id").asLong();
        moveTo(id, Instant.now().minus(1, ChronoUnit.MINUTES));
        Browser buyer = new Browser(mvc);
        AuthTestSupport.signUpVerified(buyer, jdbc, newEmail());
        add(buyer, shoe.sku(), 1, 200);
        String body = OrderTestSupport.ONTARIO.formatted(newEmail());
        String first = checkout(buyer, body, 200).get("orderNumber").asString();
        expireOrder(first);
        String second = checkout(buyer, body, 200).get("orderNumber").asString();
        pay(second);
        pay(first);
        assertThat(orderState(second)).isEqualTo("CONFIRMED/PAID");
        assertThat(orderState(first)).isEqualTo("CANCELLED/REFUNDED");
    }

    @Test
    void aLatePaymentWithinThePurchaseLimitIsConfirmed() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "200.00", 5);
        long id = release(admin(), shoe, 60, 1, false, 0).get("id").asLong();
        moveTo(id, Instant.now().minus(1, ChronoUnit.MINUTES));
        Browser buyer = new Browser(mvc);
        AuthTestSupport.signUpVerified(buyer, jdbc, newEmail());
        add(buyer, shoe.sku(), 1, 200);
        String number = checkout(buyer, OrderTestSupport.ONTARIO.formatted(newEmail()), 200).get("orderNumber").asString();
        expireOrder(number);
        pay(number);
        assertThat(orderState(number)).isEqualTo("CONFIRMED/PAID");
    }

    /** I28: customers whose time hasn't come don't hold up the ones behind them. */
    @Test
    void remindersReachPeopleBehindAFullPageOfCustomersWhoMustWait() throws Exception {
        Browser admin = admin();
        Shoe early = OrderTestSupport.shoe(fx, jdbc, "150.00", 5);
        long waiting = release(admin, early, 10, 1, false, 30).get("id").asLong(); // open to Elite Collectors only
        String tag = UUID.randomUUID().toString().substring(0, 8);
        jdbc.sql("""
                        WITH people AS (
                            INSERT INTO app_user (email, password_hash, first_name, last_name, status, email_verified_at)
                            SELECT 'wait-' || :tag || '-' || n || '@example.com', 'x', 'Wait', 'Ing', 'ACTIVE', now()
                            FROM generate_series(1, 210) n RETURNING id)
                        INSERT INTO stock_alert (user_id, colourway_id, kind)
                        SELECT people.id, r.colourway_id, 'RELEASE' FROM people, product_release r WHERE r.id = :r
                        """)
                .param("tag", tag).param("r", waiting).update();
        try {
            Shoe open = OrderTestSupport.shoe(fx, jdbc, "150.00", 5);
            long id = release(admin, open, 60, 1, false, 0).get("id").asLong();
            Browser customer = new Browser(mvc);
            String email = newEmail();
            AuthTestSupport.signUpVerified(customer, jdbc, email);
            send(customer, put("/api/v1/account/reminders/releases/" + styleCode(open)), null, 204);
            moveTo(id, Instant.now().minusSeconds(5));

            alerts.sendDue();
            assertThat(AuthTestSupport.subjects(jdbc, email)).anyMatch(s -> s.startsWith("Out now"));
        } finally {
            jdbc.sql("DELETE FROM app_user WHERE email LIKE 'wait-' || :tag || '-%'").param("tag", tag).update();
        }
    }
}
