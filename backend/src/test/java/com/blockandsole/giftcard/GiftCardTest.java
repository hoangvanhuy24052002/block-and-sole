package com.blockandsole.giftcard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.auth.AuthTestSupport;
import com.blockandsole.catalog.CatalogueFixtures;
import com.blockandsole.order.OrderService;
import com.blockandsole.order.OrderTestSupport;
import com.blockandsole.payment.FakePaymentProvider;
import com.blockandsole.shared.ratelimit.RateLimiter;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** E-gift cards (Phase 10b): buying, balance checks, paying at checkout, refunds and the admin screens. */
@IntegrationTest
@Import(CatalogueFixtures.class)
class GiftCardTest {

    static final Pattern CODE = Pattern.compile("code: ([2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4})");

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    @Autowired CatalogueFixtures fx;
    @Autowired FakePaymentProvider provider;
    @Autowired OrderService orders;
    @Autowired GiftCardPurchaseService purchases;
    @Autowired RateLimiter limiter;

    Browser admin;

    @BeforeEach
    void setUp() throws Exception {
        provider.reset();
        admin = new Browser(mvc);
        AuthTestSupport.signInStaff(admin, jdbc, AuthTestSupport.newEmail(), "ADMIN");
    }

    @AfterEach
    void tearDown() {
        provider.reset();
    }

    private JsonNode read(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private ResultActions send(Browser b, MockHttpServletRequestBuilder request, String body) throws Exception {
        return b.perform(request.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String email(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    }

    /** The code in the newest gift card email to {@code to}. */
    private String codeSentTo(String to) {
        String body = jdbc.sql("SELECT body_text FROM outbox_message WHERE recipient = :e AND subject LIKE '%gift card' ORDER BY id DESC LIMIT 1")
                .param("e", to).query(String.class).single();
        Matcher m = CODE.matcher(body);
        assertThat(m.find()).as("the email holds a code").isTrue();
        return m.group(1);
    }

    /** Issues a card through the admin API and returns its code (read from the recipient's email). */
    private String issue(String amount, String to) throws Exception {
        send(admin, post("/api/v1/admin/gift-cards"), """
                {"amount":%s,"recipientName":"Robin","recipientEmail":"%s","reason":"Test card"}""".formatted(amount, to))
                .andExpect(status().isCreated());
        return codeSentTo(to);
    }

    private long cardId(String code) {
        return jdbc.sql("SELECT id FROM gift_card WHERE code_hash = :h")
                .param("h", GiftCardService.hash(GiftCardService.normalise(code).orElseThrow())).query(Long.class).single();
    }

    private BigDecimal balance(long cardId) {
        return jdbc.sql("SELECT balance FROM gift_card WHERE id = :id").param("id", cardId).query(BigDecimal.class).single();
    }

    @Test
    void codesAreRandomReadableAndOnlyStoredAsHashes() {
        String code = GiftCardService.newCode();
        assertThat(code).matches("[2-9A-HJ-NP-Z]{4}(-[2-9A-HJ-NP-Z]{4}){3}");
        assertThat(GiftCardService.normalise(code.toLowerCase().replace("-", " "))).contains(code.replace("-", ""));
        assertThat(GiftCardService.normalise("0000-1111-OOOO-IIII")).isEmpty();
        assertThat(GiftCardService.newCode()).isNotEqualTo(code);
    }

    @Test
    void aShopperBuysACardAndTheRecipientGetsTheCodeOnceItIsPaid() throws Exception {
        Browser buyer = new Browser(mvc);
        buyer.perform(get("/api/v1/gift-cards/options")).andExpect(status().isOk())
                .andExpect(jsonPath("$.presets[0]").value(25)).andExpect(jsonPath("$.min").value(10))
                .andExpect(jsonPath("$.max").value(500)).andExpect(jsonPath("$.paymentsAvailable").value(true));
        String recipient = email("friend");
        String key = UUID.randomUUID().toString();
        String body = """
                {"amount":%s,"recipientName":"Alex","recipientEmail":"%s","senderName":"Jordan",
                 "message":"Happy birthday!","buyerEmail":"%s"}""";
        String buyerEmail = email("buyer");
        // Amounts are whole dollars from $10 to $500; text is plain.
        for (String bad : new String[] {"12.50", "5", "600"}) {
            send(buyer, post("/api/v1/gift-cards/purchases").header("Idempotency-Key", UUID.randomUUID().toString()),
                    body.formatted(bad, recipient, buyerEmail))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("amount"));
        }
        send(buyer, post("/api/v1/gift-cards/purchases").header("Idempotency-Key", UUID.randomUUID().toString()),
                body.formatted("50", recipient, buyerEmail).replace("Happy birthday!", "<b>hi</b>"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("message"));

        JsonNode started = read(send(buyer, post("/api/v1/gift-cards/purchases").header("Idempotency-Key", key),
                body.formatted("75", recipient, buyerEmail)).andExpect(status().isOk()));
        String number = started.get("purchaseNumber").asString();
        assertThat(number).matches("GC-[0-9A-Z]{8}");
        assertThat(started.get("clientSecret").asString()).isEqualTo("pi_" + number + "_secret");
        assertThat(started.get("amount").decimalValue()).isEqualByComparingTo("75");
        // A double-click returns the same purchase and payment.
        JsonNode again = read(send(buyer, post("/api/v1/gift-cards/purchases").header("Idempotency-Key", key),
                body.formatted("75", recipient, buyerEmail)).andExpect(status().isOk()));
        assertThat(again.get("purchaseNumber").asString()).isEqualTo(number);
        assertThat(provider.starts.get()).isEqualTo(1);
        // Nothing is issued before payment.
        buyer.perform(post("/api/v1/gift-cards/purchases/" + number + "/confirm").header("Idempotency-Key", key))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("AWAITING_PAYMENT"));
        assertThat(AuthTestSupport.subjects(jdbc, recipient)).isEmpty();

        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/v1/payments/stripe/webhook").contentType(MediaType.APPLICATION_JSON)
                            .header("Stripe-Signature", FakePaymentProvider.SIGNATURE)
                            .content(FakePaymentProvider.event("evt_" + number + i, "payment_intent.succeeded", "pi_" + number)))
                    .andExpect(status().isOk());
        }
        buyer.perform(post("/api/v1/gift-cards/purchases/" + number + "/confirm").header("Idempotency-Key", key))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.recipientEmail").value(recipient.charAt(0) + "•••@example.com"));
        buyer.perform(post("/api/v1/gift-cards/purchases/" + number + "/confirm").header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());

        String code = codeSentTo(recipient);
        long card = cardId(code);
        assertThat(balance(card)).isEqualByComparingTo("75");
        assertThat(jdbc.sql("SELECT count(*) FROM gift_card_purchase WHERE purchase_number = :n AND gift_card_id = :c")
                .param("n", number).param("c", card).query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT kind FROM gift_card_transaction WHERE gift_card_id = :c").param("c", card)
                .query(String.class).list()).containsExactly("ISSUE");
        String recipientMail = jdbc.sql("SELECT body_text FROM outbox_message WHERE recipient = :e").param("e", recipient)
                .query(String.class).single();
        assertThat(recipientMail).contains("Jordan sent you a $75.00").contains("Happy birthday!");
        String receipt = jdbc.sql("SELECT body_text FROM outbox_message WHERE recipient = :e").param("e", buyerEmail)
                .query(String.class).single();
        assertThat(receipt).contains(number).doesNotContain(code);
        // The ledger is append-only.
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM gift_card_transaction WHERE gift_card_id = :c").param("c", card).update())
                .hasMessageContaining("append-only");
    }

    @Test
    void anyoneChecksABalanceButGuessingIsLimited() throws Exception {
        String code = issue("40", email("balance"));
        Browser shopper = new Browser(mvc);
        limiter.reset(GiftCardService.LOOKUP_PER_IP, shopper.ip());
        send(shopper, post("/api/v1/gift-cards/balance"), "{\"code\":\"" + code.toLowerCase().replace("-", " ") + "\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.balance").value(40.0))
                .andExpect(jsonPath("$.last4").value(code.substring(15))).andExpect(jsonPath("$.status").value("ACTIVE"));
        send(shopper, post("/api/v1/gift-cards/balance"), "{\"code\":\"2222-3333-4444-5555\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].code").value("NOT_FOUND"));
        for (int i = 2; i < 30; i++) {
            send(shopper, post("/api/v1/gift-cards/balance"), "{\"code\":\"nope\"}").andExpect(status().isBadRequest());
        }
        send(shopper, post("/api/v1/gift-cards/balance"), "{\"code\":\"" + code + "\"}").andExpect(status().isTooManyRequests());
        limiter.reset(GiftCardService.LOOKUP_PER_IP, shopper.ip());
    }

    @Test
    void aGiftCardPaysPartOfAnOrderAfterTaxAndStaffRefundsTheCardFirst() throws Exception {
        String code = issue("20", email("partial"));
        long card = cardId(code);
        OrderTestSupport.Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "100.00", 3);
        Browser guest = new Browser(mvc);
        limiter.reset(GiftCardService.LOOKUP_PER_IP, guest.ip());
        send(guest, post("/api/v1/cart/items"), "{\"sku\":\"%s\",\"quantity\":1}".formatted(shoe.sku())).andExpect(status().isOk());
        String withCard = OrderTestSupport.ONTARIO.formatted(email("buyer")).replace("\"delivery\"", "\"giftCardCode\":\"" + code + "\",\"delivery\"");
        // $100 shoe, free delivery from $99, 13% HST: $113.00, of which the card pays $20.00.
        send(guest, post("/api/v1/checkout/quote"), withCard).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(113.0)).andExpect(jsonPath("$.giftCard.applied").value(20.0))
                .andExpect(jsonPath("$.giftCard.last4").value(code.substring(15))).andExpect(jsonPath("$.amountDue").value(93.0));
        JsonNode started = read(send(guest, post("/api/v1/checkout").header("Idempotency-Key", UUID.randomUUID().toString()),
                withCard).andExpect(status().isOk()));
        String number = started.get("orderNumber").asString();
        assertThat(started.get("amountDue").decimalValue()).isEqualByComparingTo("93.00");
        assertThat(provider.status("pi_" + number).amount()).isEqualByComparingTo("93.00");
        assertThat(balance(card)).isEqualByComparingTo("0");
        provider.states.put("pi_" + number, new com.blockandsole.payment.PaymentProvider.Status("SUCCEEDED", new BigDecimal("93.00")));
        guest.perform(post("/api/v1/checkout/" + number + "/confirm")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentStatus").value("PAID"))
                .andExpect(jsonPath("$.giftCardAmount").value(20.0)).andExpect(jsonPath("$.giftCardLast4").value(code.substring(15)));

        // Refund $100: $93 to the card, $7 back to the gift card at once.
        send(admin, post("/api/v1/admin/orders/" + number + "/refunds"), "{\"amount\":100.00,\"refundedSoFar\":0,\"reason\":\"GOODWILL\"}")
                .andExpect(status().isCreated());
        assertThat(balance(card)).isEqualByComparingTo("7");
        record Row(BigDecimal amount, BigDecimal gift, String status) {
        }
        Row refund = jdbc.sql("SELECT r.amount, r.gift_card_amount, r.status FROM refund r JOIN customer_order o ON o.id = r.order_id WHERE o.order_number = :n")
                .param("n", number).query((rs, n) -> new Row(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getString(3))).single();
        assertThat(refund.amount()).isEqualByComparingTo("100");
        assertThat(refund.gift()).isEqualByComparingTo("7");
        assertThat(refund.status()).isEqualTo("PENDING");
        // The outbox asks the provider for the card part only.
        long refundId = jdbc.sql("SELECT r.id FROM refund r JOIN customer_order o ON o.id = r.order_id WHERE o.order_number = :n")
                .param("n", number).query(Long.class).single();
        assertThat(jdbc.sql("SELECT amount - gift_card_amount FROM refund WHERE id = :id").param("id", refundId)
                .query(BigDecimal.class).single()).isEqualByComparingTo("93");
        // The last $13 can only go to the gift card.
        send(admin, post("/api/v1/admin/orders/" + number + "/refunds"), "{\"amount\":13.00,\"refundedSoFar\":100.00,\"reason\":\"GOODWILL\"}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.paymentStatus").value("REFUNDED"));
        assertThat(balance(card)).isEqualByComparingTo("20");
        assertThat(jdbc.sql("SELECT kind FROM gift_card_transaction WHERE gift_card_id = :c ORDER BY id").param("c", card)
                .query(String.class).list()).containsExactly("ISSUE", "REDEEM", "REFUND", "REFUND");
    }

    @Test
    void aGiftCardThatCoversEverythingConfirmsTheOrderWithoutACardPayment() throws Exception {
        String code = issue("500", email("full"));
        long card = cardId(code);
        OrderTestSupport.Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "80.00", 2);
        provider.configured = false; // no card payment is needed
        Browser guest = new Browser(mvc);
        limiter.reset(GiftCardService.LOOKUP_PER_IP, guest.ip());
        send(guest, post("/api/v1/cart/items"), "{\"sku\":\"%s\",\"quantity\":1}".formatted(shoe.sku())).andExpect(status().isOk());
        String customer = email("full-buyer");
        String withCard = OrderTestSupport.ONTARIO.formatted(customer).replace("\"delivery\"", "\"giftCardCode\":\"" + code + "\",\"delivery\"");
        JsonNode started = read(send(guest, post("/api/v1/checkout").header("Idempotency-Key", UUID.randomUUID().toString()),
                withCard).andExpect(status().isOk()));
        String number = started.get("orderNumber").asString();
        assertThat(started.get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(started.has("clientSecret")).isFalse();
        assertThat(provider.starts.get()).isZero();
        // $80 + $9.99 delivery + 13% HST = $101.69.
        assertThat(balance(card)).isEqualByComparingTo("398.31");
        assertThat(AuthTestSupport.subjects(jdbc, customer)).contains("Order " + number + " confirmed");

        // Staff cancel it: everything goes back to the gift card, nothing to the provider.
        send(admin, post("/api/v1/admin/orders/" + number + "/cancel"), "{\"reason\":\"Item damaged in the warehouse\"}")
                .andExpect(status().isOk());
        assertThat(balance(card)).isEqualByComparingTo("500");
        assertThat(jdbc.sql("""
                        SELECT r.reason || ' ' || r.amount || ' ' || r.gift_card_amount || ' ' || r.status FROM refund r
                        JOIN customer_order o ON o.id = r.order_id WHERE o.order_number = :n""")
                .param("n", number).query(String.class).single()).isEqualTo("CANCELLED 101.69 101.69 SUCCEEDED");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_message WHERE subject = :n AND kind <> 'EMAIL'").param("n", number)
                .query(Long.class).single()).isZero();
    }

    @Test
    void anUnpaidOrderThatExpiresGivesTheGiftCardItsMoneyBack() throws Exception {
        String code = issue("30", email("expiry"));
        long card = cardId(code);
        OrderTestSupport.Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "120.00", 2);
        Browser guest = new Browser(mvc);
        limiter.reset(GiftCardService.LOOKUP_PER_IP, guest.ip());
        send(guest, post("/api/v1/cart/items"), "{\"sku\":\"%s\",\"quantity\":1}".formatted(shoe.sku())).andExpect(status().isOk());
        String withCard = OrderTestSupport.ONTARIO.formatted(email("late")).replace("\"delivery\"", "\"giftCardCode\":\"" + code + "\",\"delivery\"");
        String number = read(send(guest, post("/api/v1/checkout").header("Idempotency-Key", UUID.randomUUID().toString()),
                withCard).andExpect(status().isOk())).get("orderNumber").asString();
        assertThat(balance(card)).isEqualByComparingTo("0");
        jdbc.sql("UPDATE customer_order SET expires_at = now() - interval '1 minute' WHERE order_number = :n").param("n", number).update();
        orders.expireDue();
        assertThat(balance(card)).isEqualByComparingTo("30");
        assertThat(jdbc.sql("SELECT kind FROM gift_card_transaction WHERE gift_card_id = :c ORDER BY id").param("c", card)
                .query(String.class).list()).containsExactly("ISSUE", "REDEEM", "RELEASE");
    }

    @Test
    void staffDisableEnableAndReissueCardsWithoutEverSeeingACode() throws Exception {
        String first = email("lost");
        String code = issue("60", first);
        long card = cardId(code);
        JsonNode detail = read(admin.perform(get("/api/v1/admin/gift-cards/" + card)).andExpect(status().isOk()));
        assertThat(detail.toString()).doesNotContain(code).doesNotContain(code.replace("-", ""));
        assertThat(detail.get("ledger").get(0).get("kind").asString()).isEqualTo("ISSUE");
        admin.perform(get("/api/v1/admin/gift-cards").param("q", code.substring(15))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(card));

        Browser shopper = new Browser(mvc);
        limiter.reset(GiftCardService.LOOKUP_PER_IP, shopper.ip());
        send(admin, post("/api/v1/admin/gift-cards/" + card + "/disable"),
                "{\"reason\":\"Reported stolen\",\"version\":%d}".formatted(detail.get("version").asLong()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DISABLED"));
        OrderTestSupport.Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "50.00", 1);
        send(shopper, post("/api/v1/cart/items"), "{\"sku\":\"%s\",\"quantity\":1}".formatted(shoe.sku())).andExpect(status().isOk());
        send(shopper, post("/api/v1/checkout/quote"), """
                {"delivery":"STANDARD","address":{"line1":"1 King St W","city":"Toronto","province":"ON","postalCode":"M5H 1A1"},
                 "giftCardCode":"%s"}""".formatted(code))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].code").value("DISABLED"));

        long version = read(admin.perform(get("/api/v1/admin/gift-cards/" + card))).get("version").asLong();
        send(admin, post("/api/v1/admin/gift-cards/" + card + "/enable"), "{\"version\":%d}".formatted(version))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
        version = read(admin.perform(get("/api/v1/admin/gift-cards/" + card))).get("version").asLong();
        send(admin, post("/api/v1/admin/gift-cards/" + card + "/reissue"),
                "{\"reason\":\"Email deleted\",\"version\":%d}".formatted(version - 1))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
        String second = email("found");
        JsonNode replacement = read(send(admin, post("/api/v1/admin/gift-cards/" + card + "/reissue"),
                "{\"reason\":\"Email deleted\",\"recipientEmail\":\"%s\",\"version\":%d}".formatted(second, version))
                .andExpect(status().isCreated()));
        assertThat(replacement.get("balance").decimalValue()).isEqualByComparingTo("60");
        assertThat(replacement.get("replacesId").asLong()).isEqualTo(card);
        assertThat(balance(card)).isEqualByComparingTo("0");
        String newCode = codeSentTo(second);
        assertThat(newCode).isNotEqualTo(code);
        send(shopper, post("/api/v1/gift-cards/balance"), "{\"code\":\"" + code + "\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DISABLED"));
        version = read(admin.perform(get("/api/v1/admin/gift-cards/" + card))).get("version").asLong();
        send(admin, post("/api/v1/admin/gift-cards/" + card + "/enable"), "{\"version\":%d}".formatted(version))
                .andExpect(status().isConflict());

        // Audited, without the code.
        String audit = jdbc.sql("SELECT string_agg(action || ' ' || COALESCE(after_data::TEXT, ''), ' | ') FROM audit_log WHERE entity_type = 'gift-card' AND entity_id = :id")
                .param("id", Long.toString(card)).query(String.class).single();
        assertThat(audit).contains("gift-card.issue").contains("gift-card.disable").contains("gift-card.enable")
                .contains("gift-card.reissue").doesNotContain(code).doesNotContain(newCode);

        Browser customer = new Browser(mvc);
        AuthTestSupport.signUpVerified(customer, jdbc, AuthTestSupport.newEmail());
        customer.perform(get("/api/v1/admin/gift-cards")).andExpect(status().isForbidden());
    }

    /** Starts a $75 purchase for {@code recipient} and returns its number. */
    private String startPurchase(String recipient) throws Exception {
        return read(send(new Browser(mvc), post("/api/v1/gift-cards/purchases").header("Idempotency-Key", UUID.randomUUID().toString()), """
                {"amount":75,"recipientName":"Alex","recipientEmail":"%s","senderName":"Jordan","buyerEmail":"%s"}"""
                .formatted(recipient, email("buyer"))).andExpect(status().isOk())).get("purchaseNumber").asString();
    }

    private String purchaseStatus(String number) {
        return jdbc.sql("SELECT status FROM gift_card_purchase WHERE purchase_number = :n").param("n", number)
                .query(String.class).single();
    }

    @Test
    void aGiftCardIsIssuedWhenTheProviderRepeatsAWebhookThatFailed() throws Exception {
        String recipient = email("retry");
        String number = startPurchase(recipient);
        MockHttpServletRequestBuilder paid = post("/api/v1/payments/stripe/webhook").contentType(MediaType.APPLICATION_JSON)
                .header("Stripe-Signature", FakePaymentProvider.SIGNATURE)
                .content(FakePaymentProvider.event("evt_retry_" + number, "payment_intent.succeeded", "pi_" + number));
        jdbc.sql("ALTER TABLE gift_card_purchase ADD CONSTRAINT simulated_failure CHECK (purchase_number <> '" + number
                + "' OR status <> 'PAID') NOT VALID").update();
        try {
            assertThat(mvc.perform(paid).andReturn().getResponse().getStatus()).isGreaterThanOrEqualTo(400);
        } finally {
            jdbc.sql("ALTER TABLE gift_card_purchase DROP CONSTRAINT simulated_failure").update();
        }
        assertThat(purchaseStatus(number)).isEqualTo("AWAITING_PAYMENT");

        mvc.perform(paid).andExpect(status().isOk());
        mvc.perform(paid).andExpect(status().isOk());
        assertThat(purchaseStatus(number)).isEqualTo("PAID");
        assertThat(AuthTestSupport.subjects(jdbc, recipient)).hasSize(1);
    }

    @Test
    void theConfirmationPageIssuesTheCardWhenNoWebhookArrived() throws Exception {
        String recipient = email("confirm");
        Browser buyer = new Browser(mvc);
        String key = UUID.randomUUID().toString();
        String number = read(send(buyer, post("/api/v1/gift-cards/purchases").header("Idempotency-Key", key), """
                {"amount":75,"recipientName":"Alex","recipientEmail":"%s","senderName":"Jordan","buyerEmail":"%s"}"""
                .formatted(recipient, email("buyer"))).andExpect(status().isOk())).get("purchaseNumber").asString();
        provider.states.put("pi_" + number, new com.blockandsole.payment.PaymentProvider.Status("SUCCEEDED", new BigDecimal("75.00")));
        for (int i = 0; i < 2; i++) {
            buyer.perform(post("/api/v1/gift-cards/purchases/" + number + "/confirm").header("Idempotency-Key", key))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAID"));
        }
        assertThat(AuthTestSupport.subjects(jdbc, recipient)).hasSize(1);
        assertThat(jdbc.sql("SELECT count(*) FROM gift_card WHERE recipient_email = :e").param("e", recipient)
                .query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void thePurchaseCheckIssuesCardsThatWerePaidWithoutAWebhook() throws Exception {
        String recipient = email("missed");
        String paid = startPurchase(recipient);
        String abandoned = startPurchase(email("abandoned"));
        String wrongAmount = startPurchase(email("wrong"));
        jdbc.sql("UPDATE gift_card_purchase SET created_at = now() - INTERVAL '1 hour' WHERE purchase_number IN (:n)")
                .param("n", java.util.List.of(paid, abandoned, wrongAmount)).update();
        provider.states.put("pi_" + paid, new com.blockandsole.payment.PaymentProvider.Status("SUCCEEDED", new BigDecimal("75.00")));
        provider.states.put("pi_" + wrongAmount, new com.blockandsole.payment.PaymentProvider.Status("SUCCEEDED", new BigDecimal("7.50")));

        purchases.checkUnpaid();
        purchases.checkUnpaid();
        assertThat(purchaseStatus(paid)).isEqualTo("PAID");
        assertThat(AuthTestSupport.subjects(jdbc, recipient)).hasSize(1);
        assertThat(purchaseStatus(abandoned)).isEqualTo("AWAITING_PAYMENT");
        assertThat(purchaseStatus(wrongAmount)).isEqualTo("AWAITING_PAYMENT");
    }

    @Test
    void editedDetailsCanUseTheSameGiftCardAgain() throws Exception {
        String code = issue("30", email("edit"));
        long card = cardId(code);
        OrderTestSupport.Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "120.00", 2);
        Browser guest = new Browser(mvc);
        limiter.reset(GiftCardService.LOOKUP_PER_IP, guest.ip());
        send(guest, post("/api/v1/cart/items"), "{\"sku\":\"%s\",\"quantity\":1}".formatted(shoe.sku())).andExpect(status().isOk());
        String withCard = OrderTestSupport.ONTARIO.formatted(email("editor")).replace("\"delivery\"", "\"giftCardCode\":\"" + code + "\",\"delivery\"");
        send(guest, post("/api/v1/checkout").header("Idempotency-Key", UUID.randomUUID().toString()), withCard).andExpect(status().isOk());
        assertThat(balance(card)).isEqualByComparingTo("0");
        send(guest, post("/api/v1/checkout/quote"), withCard).andExpect(status().isOk())
                .andExpect(jsonPath("$.giftCard.applied").value(30.0));
        assertThat(balance(card)).isEqualByComparingTo("0");
        send(guest, post("/api/v1/checkout").header("Idempotency-Key", UUID.randomUUID().toString()),
                withCard.replace("1 King St W", "99 Queen St W")).andExpect(status().isOk());
        assertThat(balance(card)).isEqualByComparingTo("0");
        assertThat(jdbc.sql("SELECT kind FROM gift_card_transaction WHERE gift_card_id = :c ORDER BY id").param("c", card)
                .query(String.class).list()).containsExactly("ISSUE", "REDEEM", "RELEASE", "REDEEM");
    }

    @Test
    void aChangedRecipientNeverReturnsThePurchaseForTheOldOne() throws Exception {
        String key = UUID.randomUUID().toString();
        String order = """
                {"amount":75,"recipientName":"Alex","recipientEmail":"%s","senderName":"Jordan","buyerEmail":"jordan@example.com"}""";
        String wrong = order.formatted(email("typo"));
        send(new Browser(mvc), post("/api/v1/gift-cards/purchases").header("Idempotency-Key", key), wrong).andExpect(status().isOk());
        send(new Browser(mvc), post("/api/v1/gift-cards/purchases").header("Idempotency-Key", key), order.formatted(email("right")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CHECKOUT_CHANGED"));
        send(new Browser(mvc), post("/api/v1/gift-cards/purchases").header("Idempotency-Key", key), wrong).andExpect(status().isOk());
    }

    @Test
    void aRefundForAReplacedCardGoesToTheNewestCard() throws Exception {
        String code = issue("300", email("replaced"));
        long card = cardId(code);
        OrderTestSupport.Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "100.00", 3);
        Browser guest = new Browser(mvc);
        limiter.reset(GiftCardService.LOOKUP_PER_IP, guest.ip());
        send(guest, post("/api/v1/cart/items"), "{\"sku\":\"%s\",\"quantity\":1}".formatted(shoe.sku())).andExpect(status().isOk());
        String buyer = email("replaced-buyer");
        String number = read(send(guest, post("/api/v1/checkout").header("Idempotency-Key", UUID.randomUUID().toString()),
                OrderTestSupport.ONTARIO.formatted(buyer).replace("\"delivery\"", "\"giftCardCode\":\"" + code + "\",\"delivery\""))
                .andExpect(status().isOk())).get("orderNumber").asString();
        long second = reissue(card);
        long third = reissue(second);

        send(admin, post("/api/v1/admin/orders/" + number + "/refunds"),
                "{\"amount\":13.00,\"reason\":\"GOODWILL\",\"refundedSoFar\":0}").andExpect(status().isCreated());
        assertThat(balance(card)).isEqualByComparingTo("0");
        assertThat(balance(second)).isEqualByComparingTo("0");
        assertThat(balance(third)).isEqualByComparingTo("200"); // 300 - 113 + 13
        String last4 = jdbc.sql("SELECT last4 FROM gift_card WHERE id = :id").param("id", third).query(String.class).single();
        assertThat(jdbc.sql("SELECT body_text FROM outbox_message WHERE recipient = :e AND subject LIKE '%refunded%'")
                .param("e", buyer).query(String.class).single()).contains("gift card ending " + last4);
        // The rest, on cancelling the order, goes there too.
        send(admin, post("/api/v1/admin/orders/" + number + "/cancel"), "{\"reason\":\"Item damaged in the warehouse\"}")
                .andExpect(status().isOk());
        assertThat(balance(third)).isEqualByComparingTo("300");
        assertThat(balance(card)).isEqualByComparingTo("0");
    }

    /** Replaces a card and returns the new card's id. */
    private long reissue(long card) throws Exception {
        long version = read(admin.perform(get("/api/v1/admin/gift-cards/" + card))).get("version").asLong();
        return read(send(admin, post("/api/v1/admin/gift-cards/" + card + "/reissue"),
                "{\"reason\":\"Email deleted\",\"version\":%d}".formatted(version)).andExpect(status().isCreated())).get("id").asLong();
    }
}
