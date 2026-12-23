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
import java.sql.Timestamp;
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
 * Release draws (Phase 13b, D87–D91): entry rules, a draw run twice (also at the same moment) changes nothing,
 * winners pay for their held pair through the bag, unpaid holds pass to the waitlist in draw order, and the
 * draw closes into first-come sales.
 */
@IntegrationTest
@Import(CatalogueFixtures.class)
class DrawTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired CatalogueFixtures fx;
    @Autowired ObjectMapper json;
    @Autowired FakePaymentProvider provider;
    @Autowired com.blockandsole.order.OrderService orders;
    @Autowired DrawService draws;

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

    private Browser member() throws Exception {
        Browser b = new Browser(mvc);
        AuthTestSupport.signUpVerified(b, jdbc, newEmail());
        return b;
    }

    private String styleCode(Shoe shoe) {
        return jdbc.sql("SELECT c.style_code FROM product_variant v JOIN colourway c ON c.id = v.colourway_id WHERE v.sku = :s")
                .param("s", shoe.sku()).query(String.class).single();
    }

    /** A draw release of the shoe's colour: entries open in a minute, the draw in an hour. */
    private long drawRelease(Browser admin, Shoe shoe, int limit) throws Exception {
        Instant now = Instant.now();
        JsonNode r = send(admin, post("/api/v1/admin/releases"), """
                {"styleCode":"%s","releaseAt":"%s","purchaseLimit":%d,"membersOnly":true,"method":"DRAW","entryOpensAt":"%s"}"""
                .formatted(styleCode(shoe), now.plus(60, ChronoUnit.MINUTES), limit, now.plus(1, ChronoUnit.MINUTES)), 201);
        assertThat(r.get("method").asString()).isEqualTo("DRAW");
        assertThat(r.get("drawPhase").asString()).isEqualTo("NOT_OPEN");
        return r.get("id").asLong();
    }

    private void openEntries(long releaseId) {
        jdbc.sql("UPDATE product_release SET entry_opens_at = :at WHERE id = :id")
                .param("at", Timestamp.from(Instant.now().minus(1, ChronoUnit.HOURS))).param("id", releaseId).update();
    }

    private void closeEntries(long releaseId) {
        jdbc.sql("UPDATE product_release SET release_at = :at WHERE id = :id")
                .param("at", Timestamp.from(Instant.now().minus(1, ChronoUnit.MINUTES))).param("id", releaseId).update();
    }

    private JsonNode enter(Browser b, Shoe shoe, int expected) throws Exception {
        return send(b, put("/api/v1/releases/" + styleCode(shoe) + "/entry"), "{\"sku\":\"%s\"}".formatted(shoe.sku()), expected);
    }

    private JsonNode add(Browser b, String sku, int expected) throws Exception {
        return send(b, post("/api/v1/cart/items"), "{\"sku\":\"%s\",\"quantity\":1}".formatted(sku), expected);
    }

    private JsonNode checkout(Browser b, int expected) throws Exception {
        return send(b, post("/api/v1/checkout").header("Idempotency-Key", UUID.randomUUID().toString()),
                OrderTestSupport.ONTARIO.formatted(newEmail()), expected);
    }

    private void pay(String number) throws Exception {
        mvc.perform(post("/api/v1/payments/stripe/webhook").contentType(MediaType.APPLICATION_JSON)
                        .header("Stripe-Signature", FakePaymentProvider.SIGNATURE)
                        .content(FakePaymentProvider.event("evt_" + number, "payment_intent.succeeded", "pi_" + number)))
                .andExpect(status().isOk());
    }

    private List<String> statuses(long releaseId) {
        return jdbc.sql("SELECT status FROM draw_entry WHERE release_id = :r ORDER BY draw_rank NULLS LAST, id")
                .param("r", releaseId).query(String.class).list();
    }

    private int activeHolds(long releaseId) {
        return jdbc.sql("""
                        SELECT count(*) FROM stock_reservation sr JOIN draw_entry de ON sr.reference = 'DRAW-' || de.id
                        WHERE de.release_id = :r AND sr.status = 'ACTIVE'
                        """)
                .param("r", releaseId).query(Integer.class).single();
    }

    /** Makes a held pair's 24 hours run out. */
    private void lapse(long releaseId, String status) {
        jdbc.sql("UPDATE draw_entry SET pay_by = :at WHERE release_id = :r AND status = :s")
                .param("at", Timestamp.from(Instant.now().minus(1, ChronoUnit.MINUTES))).param("r", releaseId)
                .param("s", status).update();
    }

    private JsonNode panel(Browser b, Shoe shoe) throws Exception {
        return read(b, "/api/v1/products/" + shoe.slug() + "/release").at("/releases/0");
    }

    private int emails(String subjectStart, long releaseId) {
        return jdbc.sql("""
                        SELECT count(*) FROM outbox_message m
                        WHERE m.subject LIKE :s AND m.recipient IN
                          (SELECT u.email FROM draw_entry de JOIN app_user u ON u.id = de.user_id WHERE de.release_id = :r)
                        """)
                .param("s", subjectStart + "%").param("r", releaseId).query(Integer.class).single();
    }

    // --- tests -------------------------------------------------------------------------------------

    @Test
    void onlyVerifiedMembersEnterOncePerReleaseWhileEntriesAreOpen() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "250.00", 1);
        long id = drawRelease(admin(), shoe, 1);

        Browser member = member();
        assertThat(enter(member, shoe, 409).get("code").asString()).isEqualTo("RELEASE_CLOSED"); // not open yet
        openEntries(id);

        send(new Browser(mvc), put("/api/v1/releases/" + styleCode(shoe) + "/entry"), "{\"sku\":\"%s\"}".formatted(shoe.sku()), 401);
        Browser unverified = new Browser(mvc);
        AuthTestSupport.signUp(unverified, jdbc, newEmail());
        assertThat(enter(unverified, shoe, 403).get("code").asString()).isEqualTo("MEMBERS_ONLY");

        JsonNode entry = enter(member, shoe, 200);
        assertThat(entry.get("status").asString()).isEqualTo("ENTERED");
        enter(member, shoe, 200); // the same size again: still one entry
        assertThat(statuses(id)).containsExactly("ENTERED");
        assertThat(emails("You're in the draw", id)).isEqualTo(1);
        assertThat(panel(member, shoe).at("/entry/status").asString()).isEqualTo("ENTERED");
        assertThat(panel(member, shoe).get("drawPhase").asString()).isEqualTo("OPEN");

        // Nothing sells first-come while the draw takes entries.
        assertThat(add(member, shoe.sku(), 409).get("code").asString()).isEqualTo("RELEASE_CLOSED");

        send(member, delete("/api/v1/releases/" + styleCode(shoe) + "/entry"), null, 204);
        assertThat(statuses(id)).containsExactly("WITHDRAWN");
        assertThat(panel(member, shoe).path("entry").isMissingNode()).isTrue();
        enter(member, shoe, 200);
        assertThat(statuses(id)).containsExactly("ENTERED");

        // The staff cannot run it before entries close; once closed, entries are refused.
        assertThat(send(admin(), post("/api/v1/admin/releases/" + id + "/draw"), null, 409).get("code").asString())
                .isEqualTo("CONFLICT");
        closeEntries(id);
        assertThat(enter(member(), shoe, 409).get("detail").asString()).isEqualTo("Entries for this draw are closed.");
        assertThat(jdbc.sql("SELECT count(*) FROM draw_event WHERE release_id = :r").param("r", id)
                .query(Integer.class).single()).isEqualTo(3); // entered, withdrawn, entered: the repeat wrote nothing
    }

    @Test
    void aDrawRunTwiceAtTheSameMomentDrawsOnce() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "250.00", 2);
        Browser admin = admin();
        long id = drawRelease(admin, shoe, 1);
        openEntries(id);
        List<Browser> members = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Browser m = member();
            enter(m, shoe, 200);
            members.add(m);
        }
        closeEntries(id);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<DrawService.RunResult>> runs = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            runs.add(pool.submit(() -> {
                start.await();
                return draws.run(id, null);
            }));
        }
        start.countDown();
        List<DrawService.RunResult> results = new ArrayList<>();
        for (Future<DrawService.RunResult> f : runs) {
            results.add(f.get());
        }
        pool.shutdown();
        assertThat(results).extracting(DrawService.RunResult::ran).containsExactlyInAnyOrder(true, false);
        assertThat(results).allSatisfy(r -> {
            assertThat(r.entries()).isEqualTo(5);
            assertThat(r.winners()).isEqualTo(2);
            assertThat(r.waitlisted()).isEqualTo(3);
        });

        // A third run through the admin API changes nothing either.
        JsonNode again = send(admin, post("/api/v1/admin/releases/" + id + "/draw"), null, 200);
        assertThat(again.get("ran").asBoolean()).isFalse();

        assertThat(statuses(id)).containsExactly("WON", "WON", "WAITLIST", "WAITLIST", "WAITLIST");
        assertThat(jdbc.sql("SELECT draw_rank FROM draw_entry WHERE release_id = :r ORDER BY draw_rank").param("r", id)
                .query(Integer.class).list()).containsExactly(1, 2, 3, 4, 5);
        assertThat(activeHolds(id)).isEqualTo(2);
        assertThat(jdbc.sql("SELECT count(*) FROM draw_event WHERE release_id = :r AND event = 'DRAWN'").param("r", id)
                .query(Integer.class).single()).isEqualTo(1);
        assertThat(emails("You won the draw", id)).isEqualTo(2);
        assertThat(emails("Draw result", id)).isEqualTo(3);

        // The staff view shows results per size and the audit trail; there is no way to pick a winner.
        JsonNode view = read(admin, "/api/v1/admin/releases/" + id + "/draw");
        assertThat(view.get("phase").asString()).isEqualTo("RESULTS");
        JsonNode size = null;
        for (JsonNode n : view.get("sizes")) {
            if (n.get("sku").asString().equals(shoe.sku())) {
                size = n;
            }
        }
        assertThat(size).isNotNull();
        assertThat(size.get("entries").asInt()).isEqualTo(5);
        assertThat(size.get("won").asInt()).isEqualTo(2);
        assertThat(size.get("waitlist").asInt()).isEqualTo(3);
        assertThat(view.get("events").size()).isGreaterThanOrEqualTo(11);

        // Waitlisted members see their place; they cannot buy first-come while holds remain.
        Browser waiting = members.stream().filter(m -> {
            try {
                return "WAITLIST".equals(panel(m, shoe).at("/entry/status").asString());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }).findFirst().orElseThrow();
        assertThat(panel(waiting, shoe).at("/entry/waitlistPosition").asInt()).isBetween(1, 3);
        // Every pair is held for a winner, so the size is sold out to everyone else.
        assertThat(add(waiting, shoe.sku(), 409).get("code").asString()).isIn("OUT_OF_STOCK", "RELEASE_CLOSED");
    }

    @Test
    void theWinnerPaysForTheHeldPairFromTheBagThenTheDrawClosesIntoFirstCome() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "250.00", 2);
        long id = drawRelease(admin(), shoe, 1);
        openEntries(id);
        Browser winner = member();
        enter(winner, shoe, 200);
        closeEntries(id);
        assertThat(draws.run(id, null).winners()).isEqualTo(1);

        JsonNode bag = read(winner, "/api/v1/cart");
        assertThat(bag.at("/items/0/sku").asString()).isEqualTo(shoe.sku());
        assertThat(bag.at("/items/0/state").asString()).isEqualTo("AVAILABLE");
        assertThat(panel(winner, shoe).at("/entry/status").asString()).isEqualTo("WON");

        // Someone else cannot take the second pair while the draw is settling.
        Browser other = member();
        assertThat(add(other, shoe.sku(), 409).get("code").asString()).isEqualTo("RELEASE_CLOSED");

        String number = checkout(winner, 200).get("orderNumber").asString();
        assertThat(activeHolds(id)).isZero(); // the hold moved into the order
        assertThat(jdbc.sql("SELECT count(*) FROM stock_reservation WHERE reference = :n AND status = 'ACTIVE'")
                .param("n", number).query(Integer.class).single()).isEqualTo(1);
        pay(number);
        assertThat(statuses(id)).containsExactly("PURCHASED");

        draws.settle(id);
        assertThat(jdbc.sql("SELECT draw_closed_at IS NOT NULL FROM product_release WHERE id = :id").param("id", id)
                .query(Boolean.class).single()).isTrue();
        // The second pair now sells first-come, within the limit.
        add(other, shoe.sku(), 200);
        assertThat(add(winner, shoe.sku(), 409).get("code").asString()).isEqualTo("PURCHASE_LIMIT");
    }

    @Test
    void anUnpaidHoldPassesToTheWaitlistInDrawOrderAndTheDrawThenCloses() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "250.00", 1);
        long id = drawRelease(admin(), shoe, 1);
        openEntries(id);
        for (int i = 0; i < 3; i++) {
            enter(member(), shoe, 200);
        }
        closeEntries(id);
        draws.run(id, null);
        assertThat(statuses(id)).containsExactly("WON", "WAITLIST", "WAITLIST");

        draws.settle(id); // nothing due yet
        assertThat(statuses(id)).containsExactly("WON", "WAITLIST", "WAITLIST");

        lapse(id, "WON");
        draws.settle(id);
        assertThat(statuses(id)).containsExactly("EXPIRED", "OFFERED", "WAITLIST");
        assertThat(activeHolds(id)).isEqualTo(1);
        assertThat(emails("A pair is yours from the waitlist", id)).isEqualTo(1);

        lapse(id, "OFFERED");
        draws.settle(id);
        assertThat(statuses(id)).containsExactly("EXPIRED", "EXPIRED", "OFFERED");

        lapse(id, "OFFERED");
        draws.settle(id);
        assertThat(statuses(id)).containsExactly("EXPIRED", "EXPIRED", "EXPIRED");
        assertThat(activeHolds(id)).isZero();
        assertThat(jdbc.sql("SELECT draw_closed_at IS NOT NULL FROM product_release WHERE id = :id").param("id", id)
                .query(Boolean.class).single()).isTrue();
        draws.settle(id); // closed: safe to repeat
        add(member(), shoe.sku(), 200);
    }

    @Test
    void aCancelledCheckoutGivesTheHeldPairBackToTheWinner() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "250.00", 1);
        long id = drawRelease(admin(), shoe, 1);
        openEntries(id);
        Browser winner = member();
        enter(winner, shoe, 200);
        enter(member(), shoe, 200);
        closeEntries(id);
        draws.run(id, null);
        if (!"WON".equals(panel(winner, shoe).at("/entry/status").asString())) {
            // The other entrant won: let their hold lapse, so this one is offered the pair.
            lapse(id, "WON");
            draws.settle(id);
        }
        String number = checkout(winner, 200).get("orderNumber").asString();
        send(winner, post("/api/v1/account/orders/" + number + "/cancel"), null, 200);
        assertThat(activeHolds(id)).isEqualTo(1); // held again for the rest of the 24 hours
        assertThat(read(winner, "/api/v1/cart").at("/items/0/state").asString()).isEqualTo("AVAILABLE");
    }

    @Test
    void buyingSomethingElseLeavesTheWonPairHeldForTheWinner() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "250.00", 1);
        Shoe other = OrderTestSupport.shoe(fx, jdbc, "80.00", 3);
        long id = drawRelease(admin(), shoe, 1);
        openEntries(id);
        Browser winner = member();
        enter(winner, shoe, 200);
        closeEntries(id);
        assertThat(draws.run(id, null).winners()).isEqualTo(1);

        // The winner takes the pair out of the bag for now and buys another shoe.
        long line = read(winner, "/api/v1/cart").at("/items/0/id").asLong();
        send(winner, delete("/api/v1/cart/items/" + line), null, 200);
        add(winner, other.sku(), 200);
        String first = checkout(winner, 200).get("orderNumber").asString();
        assertThat(activeHolds(id)).isEqualTo(1);
        pay(first);
        assertThat(statuses(id)).containsExactly("WON");
        assertThat(activeHolds(id)).isEqualTo(1);
        assertThat(onHand(shoe)).isEqualTo(1);

        // Buying the pair itself uses the win.
        add(winner, shoe.sku(), 200);
        pay(checkout(winner, 200).get("orderNumber").asString());
        assertThat(statuses(id)).containsExactly("PURCHASED");
        assertThat(activeHolds(id)).isZero();
        assertThat(onHand(shoe)).isZero();
    }

    private int onHand(Shoe shoe) {
        return jdbc.sql("SELECT SUM(i.on_hand) FROM inventory i JOIN product_variant v ON v.id = i.variant_id WHERE v.sku = :s")
                .param("s", shoe.sku()).query(Integer.class).single();
    }

    @Test
    void aWinnerWhoEditsTheirDetailsKeepsTheWonPair() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "250.00", 1);
        long id = drawRelease(admin(), shoe, 1);
        openEntries(id);
        Browser winner = member();
        enter(winner, shoe, 200);
        closeEntries(id);
        assertThat(draws.run(id, null).winners()).isEqualTo(1);
        checkout(winner, 200);
        assertThat(read(winner, "/api/v1/cart").get("readyForCheckout").asBoolean()).isTrue();
        pay(checkout(winner, 200).get("orderNumber").asString());
        assertThat(statuses(id)).containsExactly("PURCHASED");
        assertThat(onHand(shoe)).isZero();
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
    void aWinnerWhosePaymentArrivesLateGetsTheHeldPair() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "250.00", 1);
        long id = drawRelease(admin(), shoe, 1);
        openEntries(id);
        Browser winner = member();
        enter(winner, shoe, 200);
        closeEntries(id);
        assertThat(draws.run(id, null).winners()).isEqualTo(1);
        String number = checkout(winner, 200).get("orderNumber").asString();
        expireOrder(number);
        assertThat(activeHolds(id)).isEqualTo(1);
        pay(number);
        assertThat(orderState(number)).isEqualTo("CONFIRMED/PAID");
        assertThat(statuses(id)).containsExactly("PURCHASED");
        assertThat(activeHolds(id)).isZero();
        assertThat(onHand(shoe)).isZero();
    }

    @Test
    void aWinnerWhoPaysAfterThePairWentToTheWaitlistIsRefunded() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "250.00", 1);
        long id = drawRelease(admin(), shoe, 1);
        openEntries(id);
        List<Browser> members = List.of(member(), member());
        for (Browser m : members) {
            enter(m, shoe, 200);
        }
        closeEntries(id);
        assertThat(draws.run(id, null).winners()).isEqualTo(1);
        Browser winner = read(members.get(0), "/api/v1/cart").get("itemCount").asInt() == 1 ? members.get(0) : members.get(1);
        String number = checkout(winner, 200).get("orderNumber").asString();
        expireOrder(number);
        lapse(id, "WON");
        draws.settle(id);
        assertThat(statuses(id)).containsExactly("EXPIRED", "OFFERED");
        pay(number);
        assertThat(orderState(number)).isEqualTo("CANCELLED/REFUNDED");
        assertThat(statuses(id)).containsExactly("EXPIRED", "OFFERED");
        assertThat(activeHolds(id)).isEqualTo(1);
        assertThat(onHand(shoe)).isEqualTo(1);
    }

    @Test
    void aPairInAnUnpaidOrderIsFreedWhenItsReleaseWasCancelled() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "250.00", 1);
        Browser admin = admin();
        long id = drawRelease(admin, shoe, 1);
        openEntries(id);
        Browser winner = member();
        enter(winner, shoe, 200);
        closeEntries(id);
        assertThat(draws.run(id, null).winners()).isEqualTo(1);
        String number = checkout(winner, 200).get("orderNumber").asString();
        send(admin, post("/api/v1/admin/releases/" + id + "/cancel"), "{\"note\":\"Recalled by the maker\",\"version\":%d}"
                .formatted(jdbc.sql("SELECT version FROM product_release WHERE id = :id").param("id", id).query(Integer.class).single()), 200);
        assertThat(statuses(id)).containsExactly("WON"); // the order decides
        send(winner, post("/api/v1/account/orders/" + number + "/cancel"), null, 200);
        assertThat(statuses(id)).containsExactly("NOT_SELECTED");
        assertThat(activeHolds(id)).isZero();
    }

    @Test
    void aDeletedAccountLeavesTheWaitlistAndFreesItsPair() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "250.00", 1);
        long id = drawRelease(admin(), shoe, 1);
        openEntries(id);
        List<Browser> members = List.of(member(), member(), member());
        for (Browser m : members) {
            enter(m, shoe, 200);
        }
        closeEntries(id);
        draws.run(id, null);
        assertThat(statuses(id)).containsExactly("WON", "WAITLIST", "WAITLIST");
        String delete = "{\"password\":\"%s\",\"confirm\":\"DELETE\"}".formatted(AuthTestSupport.PASSWORD);
        List<Browser> waiting = members.stream().filter(m -> !"WON".equals(entryStatus(m, shoe))).toList();
        Browser winner = members.stream().filter(m -> "WON".equals(entryStatus(m, shoe))).findFirst().orElseThrow();
        send(waiting.get(0), post("/api/v1/account/delete"), delete, 204);
        assertThat(statuses(id)).containsOnlyOnce("WAITLIST").containsOnlyOnce("NOT_SELECTED").containsOnlyOnce("WON");
        send(winner, post("/api/v1/account/delete"), delete, 204);
        assertThat(activeHolds(id)).isZero();
        draws.settle(id);
        assertThat(entryStatus(waiting.get(1), shoe)).isEqualTo("OFFERED");
    }

    private String entryStatus(Browser b, Shoe shoe) {
        try {
            return panel(b, shoe).at("/entry/status").asString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
