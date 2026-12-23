package com.blockandsole.rewards;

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
import com.blockandsole.shared.error.ApiException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Block & Sole Rewards (Phase 12): points on delivery and their reversal on refund, spending points at checkout,
 * no double spending, levels and their perks, bonuses, expiry, staff adjustments and who may see what.
 */
@IntegrationTest
@Import(CatalogueFixtures.class)
class RewardsTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired CatalogueFixtures fx;
    @Autowired ObjectMapper json;
    @Autowired FakePaymentProvider provider;
    @Autowired RewardsService rewards;
    @Autowired com.blockandsole.order.OrderService orders;

    @BeforeEach
    void setUp() {
        provider.reset();
    }

    // --- helpers -----------------------------------------------------------------------------------

    private JsonNode read(Browser b, String path) throws Exception {
        return json.readTree(b.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private JsonNode send(Browser b, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
                          String body, int expected) throws Exception {
        String text = b.perform(request.contentType(MediaType.APPLICATION_JSON).content(body == null ? "{}" : body))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return text.isEmpty() ? null : json.readTree(text);
    }

    private Browser staff(String role) throws Exception {
        Browser b = new Browser(mvc);
        AuthTestSupport.signInStaff(b, jdbc, newEmail(), role);
        return b;
    }

    /** Puts the shoe in the bag and starts checkout (Ontario, standard delivery). Returns the order number. */
    private String checkout(Browser b, String sku, String email) throws Exception {
        b.perform(post("/api/v1/cart/items").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"%s\",\"quantity\":1}".formatted(sku))).andExpect(status().isOk());
        return startCheckout(b, email);
    }

    private String startCheckout(Browser b, String email) throws Exception {
        String body = b.perform(post("/api/v1/checkout").header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(OrderTestSupport.ONTARIO.formatted(email)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("orderNumber").asString();
    }

    private void pay(String number) throws Exception {
        mvc.perform(post("/api/v1/payments/stripe/webhook").contentType(MediaType.APPLICATION_JSON)
                        .header("Stripe-Signature", FakePaymentProvider.SIGNATURE)
                        .content(FakePaymentProvider.event("evt_" + number, "payment_intent.succeeded", "pi_" + number)))
                .andExpect(status().isOk());
    }

    /** Staff start, pack, ship one box and mark it delivered: the real path that posts points. */
    private void shipAndDeliver(Browser manager, String number) throws Exception {
        String base = "/api/v1/admin/orders/" + number;
        send(manager, post(base + "/start"), null, 200);
        send(manager, post(base + "/pack"), null, 200);
        long item = jdbc.sql("SELECT oi.id FROM order_item oi JOIN customer_order o ON o.id = oi.order_id WHERE o.order_number = :n")
                .param("n", number).query(Long.class).single();
        JsonNode shipped = send(manager, post(base + "/shipments"), """
                {"carrier":"CANADA_POST","trackingNumber":"CP%s","items":[{"itemId":%d,"quantity":1}]}"""
                .formatted(number.substring(3), item), 201);
        long box = shipped.at("/shipments/0/id").asLong();
        JsonNode done = send(manager, post(base + "/shipments/" + box + "/status"), "{\"status\":\"DELIVERED\"}", 200);
        assertThat(done.get("status").asString()).isEqualTo("DELIVERED");
    }

    private long orderId(String number) {
        return jdbc.sql("SELECT id FROM customer_order WHERE order_number = :n").param("n", number).query(Long.class).single();
    }

    private int balance(long userId) {
        return rewards.balance(userId);
    }

    // --- tests -------------------------------------------------------------------------------------

    @Test
    void deliveryPostsPointsAndARefundTakesBackTheSameShare() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "120.00", 5);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        long userId = AuthTestSupport.signUpVerified(customer, jdbc, email);
        assertThat(balance(userId)).as("sign-up bonus once the email is confirmed").isEqualTo(500);

        String number = checkout(customer, shoe.sku(), email);
        pay(number);
        assertThat(read(customer, "/api/v1/account/orders/" + number).has("pointsEarned")).as("nothing before delivery").isFalse();
        Browser manager = staff("ORDER_MANAGER");
        shipAndDeliver(manager, number);

        // $120 of merchandise at Starter (10 points per $1). Tax and delivery earn nothing.
        JsonNode mine = read(customer, "/api/v1/account/rewards");
        assertThat(mine.at("/summary/balance").asInt()).isEqualTo(1700);
        assertThat(mine.at("/summary/level").asString()).isEqualTo("STARTER");
        assertThat(mine.at("/summary/spend").decimalValue()).isEqualByComparingTo("120.00");
        assertThat(mine.at("/summary/nextLevel").asString()).isEqualTo("STREET");
        assertThat(mine.at("/summary/spendToNext").decimalValue()).isEqualByComparingTo("130.00");
        assertThat(mine.at("/history/items/0/kind").asString()).isEqualTo("EARN");
        assertThat(mine.at("/history/items/0/points").asInt()).isEqualTo(1200);
        assertThat(mine.at("/history/items/0/orderNumber").asString()).isEqualTo(number);
        assertThat(read(customer, "/api/v1/account/orders/" + number).get("pointsEarned").asInt()).isEqualTo(1200);

        // Repeating the delivery hook posts nothing new.
        rewards.orderCompleted(orderId(number));
        assertThat(balance(userId)).isEqualTo(1700);

        // Half the money back: half the points and half the spend go.
        JsonNode order = read(manager, "/api/v1/admin/orders/" + number);
        BigDecimal half = order.get("total").decimalValue().divide(BigDecimal.TWO);
        send(manager, post("/api/v1/admin/orders/" + number + "/refunds"),
                "{\"amount\":%s,\"refundedSoFar\":0,\"reason\":\"GOODWILL\"}".formatted(half.toPlainString()), 201);
        mine = read(customer, "/api/v1/account/rewards");
        assertThat(mine.at("/summary/balance").asInt()).isEqualTo(1100);
        assertThat(mine.at("/summary/spend").decimalValue()).isEqualByComparingTo("60.00");
        assertThat(mine.at("/history/items/0/kind").asString()).isEqualTo("EARN_REVERSAL");
        assertThat(read(customer, "/api/v1/account/orders/" + number).get("pointsEarned").asInt()).isEqualTo(600);
        assertThat(read(manager, "/api/v1/admin/orders/" + number).get("pointsEarned").asInt()).isEqualTo(600);
    }

    @Test
    void pointsPayPartOfAnOrderBeforeTaxAndComeBackWhenItIsCancelled() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "120.00", 5);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        long userId = AuthTestSupport.signUpVerified(customer, jdbc, email);
        Browser admin = staff("ADMIN");
        send(admin, post("/api/v1/admin/customers/" + userId + "/rewards/adjustments"),
                "{\"points\":1500,\"reason\":\"Sorry about the late delivery\"}", 200);
        assertThat(balance(userId)).isEqualTo(2000);
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE action = 'rewards.adjust' AND entity_id = :id")
                .param("id", Long.toString(userId)).query(Integer.class).single()).isEqualTo(1);

        customer.perform(post("/api/v1/cart/items").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"%s\",\"quantity\":1}".formatted(shoe.sku()))).andExpect(status().isOk());
        send(customer, put("/api/v1/cart/reward"), "{\"points\":1500}", 400);
        send(customer, put("/api/v1/cart/reward"), "{\"points\":3000}", 400);
        JsonNode bag = send(customer, put("/api/v1/cart/reward"), "{\"points\":2000}", 200);
        assertThat(bag.at("/reward/points").asInt()).isEqualTo(2000);
        assertThat(bag.at("/reward/discount").decimalValue()).isEqualByComparingTo("10.00");
        assertThat(bag.at("/reward/maxPoints").asInt()).isEqualTo(2000);
        assertThat(bag.at("/reward/balance").asInt()).isEqualTo(2000);

        // $120 - $10 of points = $110 merchandise; delivery stays free (judged before points); 13% HST on $110.
        String number = startCheckout(customer, email);
        JsonNode order = read(customer, "/api/v1/account/orders/" + number);
        assertThat(order.get("rewardPoints").asInt()).isEqualTo(2000);
        assertThat(order.get("rewardDiscount").decimalValue()).isEqualByComparingTo("10.00");
        assertThat(order.get("discount").decimalValue()).isEqualByComparingTo("10.00");
        assertThat(order.get("shipping").decimalValue()).isEqualByComparingTo("0.00");
        assertThat(order.get("tax").decimalValue()).isEqualByComparingTo("14.30");
        assertThat(order.get("total").decimalValue()).isEqualByComparingTo("124.30");
        assertThat(balance(userId)).as("spent when the order is placed").isZero();

        pay(number);
        send(customer, post("/api/v1/account/orders/" + number + "/cancel"), null, 200);
        assertThat(balance(userId)).as("a full refund gives every point back").isEqualTo(2000);
        assertThat(read(customer, "/api/v1/account/rewards").at("/history/items/0/kind").asString()).isEqualTo("REDEEM_RETURN");
        assertThat(read(customer, "/api/v1/cart").get("reward").get("requested").asInt())
                .as("the bag forgets the points once the order is paid").isZero();
    }

    @Test
    void expiryGivesBackThePointsOfAnUnpaidOrder() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "120.00", 5);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        long userId = AuthTestSupport.signUpVerified(customer, jdbc, email);
        customer.perform(post("/api/v1/cart/items").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"%s\",\"quantity\":1}".formatted(shoe.sku()))).andExpect(status().isOk());
        send(customer, put("/api/v1/cart/reward"), "{\"points\":0}", 200);
        send(customer, delete("/api/v1/cart/reward"), null, 200);
        // 500 points is less than one step of 1,000: the bag takes none.
        JsonNode bag = send(customer, put("/api/v1/cart/reward"), "{\"points\":0}", 200);
        assertThat(bag.at("/reward/maxPoints").asInt()).isZero();
        rewards.adjust(userId, 500, "Top up", userId);
        send(customer, put("/api/v1/cart/reward"), "{\"points\":1000}", 200);
        String number = startCheckout(customer, email);
        assertThat(balance(userId)).isZero();
        jdbc.sql("UPDATE customer_order SET expires_at = now() - interval '1 minute' WHERE order_number = :n")
                .param("n", number).update();
        jdbc.sql("""
                        UPDATE customer_order SET expires_at = now() + interval '1 hour'
                        WHERE status = 'AWAITING_PAYMENT' AND order_number <> :n AND expires_at <= now()""")
                .param("n", number).update();
        orders.expireDue();
        assertThat(balance(userId)).isEqualTo(1000);
    }

    @Test
    void twoCheckoutsCannotSpendTheSamePoints() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "120.00", 5);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        long userId = AuthTestSupport.signUpVerified(customer, jdbc, email);
        rewards.adjust(userId, 500, "Top up", userId);
        String first = checkout(customer, shoe.sku(), email);
        String second = startCheckout(customer, email);
        long a = orderId(first);
        long b = orderId(second);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (long order : List.of(a, b)) {
            results.add(pool.submit(() -> {
                go.await();
                try {
                    rewards.redeem(userId, order, 1000, "TEST");
                    return true;
                } catch (ApiException e) {
                    return false;
                }
            }));
        }
        go.countDown();
        int spent = 0;
        for (Future<Boolean> r : results) {
            spent += r.get() ? 1 : 0;
        }
        pool.shutdown();
        assertThat(spent).as("only one of two simultaneous redemptions of the same 1,000 points succeeds").isEqualTo(1);
        assertThat(balance(userId)).isZero();
        assertThat(jdbc.sql("SELECT min(balance_after) FROM loyalty_transaction WHERE user_id = :u").param("u", userId)
                .query(Integer.class).single()).isZero();
    }

    @Test
    void levelsFollowSpendAndBringFreeDeliveryAndMemberOffers() throws Exception {
        Shoe big = OrderTestSupport.shoe(fx, jdbc, "300.00", 5);
        Shoe small = OrderTestSupport.shoe(fx, jdbc, "50.00", 5);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        long userId = AuthTestSupport.signUpVerified(customer, jdbc, email);
        String first = checkout(customer, big.sku(), email);
        pay(first);
        jdbc.sql("UPDATE customer_order SET status = 'DELIVERED' WHERE order_number = :n").param("n", first).update();
        rewards.orderCompleted(orderId(first));
        JsonNode mine = read(customer, "/api/v1/account/rewards");
        assertThat(mine.at("/summary/level").asString()).isEqualTo("STREET");
        assertThat(mine.at("/summary/pointsPerDollar").asInt()).isEqualTo(12);

        // Street Member: standard delivery is free under the threshold; express still costs.
        customer.perform(post("/api/v1/cart/items").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"%s\",\"quantity\":1}".formatted(small.sku()))).andExpect(status().isOk());
        JsonNode bag = read(customer, "/api/v1/cart");
        assertThat(bag.get("shipping").decimalValue()).isEqualByComparingTo("0.00");
        assertThat(bag.get("freeShippingRemaining").decimalValue()).isEqualByComparingTo("0.00");
        assertThat(bag.at("/reward/freeShipping").asBoolean()).isTrue();
        JsonNode express = read(customer, "/api/v1/cart/estimate?province=ON&delivery=EXPRESS");
        assertThat(express.get("shipping").decimalValue()).isEqualByComparingTo("19.99");
        assertThat(express.get("shippingPerk").asBoolean()).isFalse();

        // A promotion kept for Gold Sole and up does not apply; one for Street Member does.
        long promotion = jdbc.sql("""
                        INSERT INTO promotion (name, type, value, min_level, active) VALUES ('Gold night', 'PERCENT', 10, 'GOLD', TRUE)
                        RETURNING id""").query(Long.class).single();
        jdbc.sql("INSERT INTO promotion_target (promotion_id, target_type, target_id, excluded) VALUES (:p, 'PRODUCT', :t, FALSE)")
                .param("p", promotion).param("t", small.productId()).update();
        try {
            assertThat(read(customer, "/api/v1/cart").has("promotion")).isFalse();
            jdbc.sql("UPDATE promotion SET min_level = 'STREET' WHERE id = :p").param("p", promotion).update();
            assertThat(read(customer, "/api/v1/cart").at("/promotion/name").asString()).isEqualTo("Gold night");
            // Early access: opens tomorrow for everyone, now for Street Member and up.
            jdbc.sql("""
                            UPDATE promotion SET min_level = NULL, starts_at = now() + interval '1 day',
                                early_level = 'STREET', early_starts_at = now() - interval '1 hour' WHERE id = :p""")
                    .param("p", promotion).update();
            assertThat(read(customer, "/api/v1/cart").at("/promotion/name").asString()).isEqualTo("Gold night");
            Browser guest = new Browser(mvc);
            JsonNode guestBag = send(guest, post("/api/v1/cart/items"), "{\"sku\":\"%s\",\"quantity\":1}".formatted(small.sku()), 200);
            assertThat(guestBag.has("promotion")).as("guests wait for the start").isFalse();
            assertThat(guestBag.has("reward")).isFalse();
        } finally {
            jdbc.sql("UPDATE promotion SET active = FALSE WHERE id = :p").param("p", promotion).update();
        }

        // A code for Gold Sole and up is refused with the reason.
        String code = "GOLD" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        jdbc.sql("INSERT INTO coupon (code, description, type, value, min_level, active) VALUES (:c, 'Gold code', 'PERCENT', 10, 'GOLD', TRUE)")
                .param("c", code).update();
        JsonNode refused = send(customer, put("/api/v1/cart/coupon"), "{\"code\":\"%s\"}".formatted(code), 422);
        assertThat(refused.get("detail").asString()).contains("higher Block & Sole Rewards level");

        // The next delivered order earns at Street Member's rate.
        String second = startCheckout(customer, email);
        pay(second);
        jdbc.sql("UPDATE customer_order SET status = 'DELIVERED' WHERE order_number = :n").param("n", second).update();
        rewards.orderCompleted(orderId(second));
        assertThat(rewards.earnedOn(orderId(second))).isEqualTo(600);
        assertThat(balance(userId)).isEqualTo(500 + 3000 + 600);
    }

    @Test
    void bonusesForGuestOrdersReviewsAndBirthdaysAndPointsExpire() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "80.00", 5);
        String email = newEmail();
        Browser guest = new Browser(mvc);
        String guestOrder = checkout(guest, shoe.sku(), email);
        pay(guestOrder);
        jdbc.sql("UPDATE customer_order SET status = 'DELIVERED' WHERE order_number = :n").param("n", guestOrder).update();

        // Signing up with the same email and confirming it brings the guest order in, with its points.
        Browser customer = new Browser(mvc);
        long userId = AuthTestSupport.signUpVerified(customer, jdbc, email);
        assertThat(jdbc.sql("SELECT user_id FROM customer_order WHERE order_number = :n").param("n", guestOrder)
                .query(Long.class).single()).isEqualTo(userId);
        assertThat(balance(userId)).isEqualTo(500 + 800);

        // A review of a product the customer bought: points once, whatever the rating; the review says so.
        send(customer, post("/api/v1/products/" + shoe.slug() + "/reviews"),
                "{\"rating\":2,\"title\":\"Not for me\",\"body\":\"Runs narrow for my feet.\"}", 200);
        assertThat(balance(userId)).isEqualTo(1400);
        JsonNode reviews = read(customer, "/api/v1/products/" + shoe.slug() + "/reviews");
        assertThat(reviews.at("/items/0/rewarded").asBoolean()).isTrue();
        long reviewId = reviews.at("/items/0/id").asLong();
        customer.perform(delete("/api/v1/reviews/" + reviewId)).andExpect(status().is2xxSuccessful());
        send(customer, post("/api/v1/products/" + shoe.slug() + "/reviews"),
                "{\"rating\":5,\"title\":\"Changed my mind\",\"body\":\"They stretched and fit well now.\"}", 200);
        assertThat(balance(userId)).as("a second review of the same product earns nothing").isEqualTo(1400);

        // Birthday month: once a year.
        int month = LocalDate.now(ZoneId.of("America/Toronto")).getMonthValue();
        jdbc.sql("UPDATE customer_profile SET birth_date = make_date(1995, :m, 1) WHERE user_id = :u")
                .param("m", month).param("u", userId).update();
        rewards.birthdays();
        rewards.birthdays();
        assertThat(balance(userId)).isEqualTo(2400);

        // Twelve months without earning or spending: the points expire.
        jdbc.sql("UPDATE loyalty_account SET last_activity_at = now() - interval '13 months' WHERE user_id = :u")
                .param("u", userId).update();
        rewards.expire();
        assertThat(balance(userId)).isZero();
        assertThat(read(customer, "/api/v1/account/rewards").at("/history/items/0/kind").asString()).isEqualTo("EXPIRE");
    }

    @Test
    void onlyCustomersHaveRewardsAndOnlyCustomerManagersSeeOthers() throws Exception {
        Browser customer = new Browser(mvc);
        long userId = AuthTestSupport.signUpVerified(customer, jdbc, newEmail());
        Browser other = new Browser(mvc);
        long otherId = AuthTestSupport.signUpVerified(other, jdbc, newEmail());
        Browser admin = new Browser(mvc);
        long adminId = AuthTestSupport.signInStaff(admin, jdbc, newEmail(), "ADMIN");

        customer.perform(get("/api/v1/admin/customers/" + otherId + "/rewards")).andExpect(status().isForbidden());
        admin.perform(get("/api/v1/account/rewards")).andExpect(status().isForbidden());
        admin.perform(get("/api/v1/admin/customers/" + adminId + "/rewards")).andExpect(status().isNotFound());
        JsonNode seen = read(admin, "/api/v1/admin/customers/" + userId + "/rewards");
        assertThat(seen.at("/summary/balance").asInt()).isEqualTo(500);

        // Never below zero; the reason is required.
        JsonNode tooMany = send(admin, post("/api/v1/admin/customers/" + userId + "/rewards/adjustments"),
                "{\"points\":-600,\"reason\":\"Correction\"}", 400);
        assertThat(tooMany.at("/errors/0/field").asString()).isEqualTo("points");
        send(admin, post("/api/v1/admin/customers/" + userId + "/rewards/adjustments"), "{\"points\":-100}", 400);
        JsonNode after = send(admin, post("/api/v1/admin/customers/" + userId + "/rewards/adjustments"),
                "{\"points\":-100,\"reason\":\"Correction\"}", 200);
        assertThat(after.at("/summary/balance").asInt()).isEqualTo(400);
        assertThat(read(customer, "/api/v1/account/rewards").at("/history/items/0/note").asString()).isEqualTo("Correction");

        // Guests see the program, not anyone's points.
        Browser guest = new Browser(mvc);
        JsonNode program = read(guest, "/api/v1/rewards/program");
        assertThat(program.get("levels").size()).isEqualTo(4);
        assertThat(program.at("/levels/1/name").asString()).isEqualTo("Street Member");
        assertThat(program.get("redeemPoints").asInt()).isEqualTo(1000);
        guest.perform(get("/api/v1/account/rewards")).andExpect(status().isUnauthorized());
        guest.perform(put("/api/v1/cart/reward").contentType(MediaType.APPLICATION_JSON).content("{\"points\":1000}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void aLatePaymentTakesThePointsAgainOnce() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "120.00", 5);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        long userId = AuthTestSupport.signUpVerified(customer, jdbc, email);
        rewards.adjust(userId, 500, "Top up", userId);
        send(customer, post("/api/v1/cart/items"), "{\"sku\":\"%s\",\"quantity\":1}".formatted(shoe.sku()), 200);
        send(customer, put("/api/v1/cart/reward"), "{\"points\":1000}", 200);
        String number = startCheckout(customer, email);
        jdbc.sql("UPDATE customer_order SET expires_at = now() - interval '1 minute' WHERE order_number = :n").param("n", number).update();
        orders.expireDue();
        assertThat(balance(userId)).isEqualTo(1000);

        pay(number);
        assertThat(jdbc.sql("SELECT status FROM customer_order WHERE order_number = :n").param("n", number).query(String.class).single())
                .isEqualTo("CONFIRMED");
        assertThat(balance(userId)).isZero();
        // Cancelled after all: the points come back once.
        orders.cancel(orderId(number), userId);
        assertThat(balance(userId)).isEqualTo(1000);
    }

    @Test
    void goodwillPointsOnAnInactiveAccountDoNotExpireAtOnce() throws Exception {
        long userId = AuthTestSupport.signUpVerified(new Browser(mvc), jdbc, newEmail());
        long staffId = jdbc.sql("SELECT id FROM app_user ORDER BY id LIMIT 1").query(Long.class).single();
        jdbc.sql("UPDATE loyalty_account SET last_activity_at = now() - interval '5 years' WHERE user_id = :u").param("u", userId).update();
        int before = balance(userId);
        rewards.adjust(userId, 100, "Sorry about the delay", staffId);
        rewards.expire();
        assertThat(balance(userId)).isEqualTo(before + 100);
    }

    @Test
    void anOrderPaidEntirelyWithPointsGivesThemBackWhenCancelled() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "120.00", 5);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        long userId = AuthTestSupport.signUpVerified(customer, jdbc, email);
        rewards.adjust(userId, 1000, "Test", userId);
        int before = balance(userId);
        String number = checkout(customer, shoe.sku(), email);
        pay(number);
        // Not reachable with the default settings, so the order is made free by hand.
        rewards.redeem(userId, orderId(number), 1000, number);
        jdbc.sql("UPDATE customer_order SET reward_points = 1000, reward_discount = 10, discount = subtotal, shipping = 0, tax = 0, total = 0 WHERE id = :o").param("o", orderId(number)).update();
        jdbc.sql("DELETE FROM payment WHERE order_id = :o").param("o", orderId(number)).update();
        assertThat(balance(userId)).isEqualTo(before - 1000);
        orders.cancel(orderId(number), userId);
        assertThat(balance(userId)).isEqualTo(before);
    }
}
