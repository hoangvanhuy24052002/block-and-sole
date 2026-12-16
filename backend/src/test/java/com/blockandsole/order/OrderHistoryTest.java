package com.blockandsole.order;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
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
import com.blockandsole.order.OrderTestSupport.Shoe;
import com.blockandsole.payment.FakePaymentProvider;
import com.blockandsole.shared.ratelimit.RateLimiter;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Map;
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
import org.springframework.transaction.support.TransactionTemplate;
import com.blockandsole.shipping.ShipmentService;

/** Order history, cancellation, guest tracking and invoices against PostgreSQL. */
@IntegrationTest
@Import(CatalogueFixtures.class)
class OrderHistoryTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired CatalogueFixtures fx;
    @Autowired ObjectMapper json;
    @Autowired FakePaymentProvider provider;
    @Autowired ShipmentService shipments;
    @Autowired TransactionTemplate tx;
    @Autowired RateLimiter limiter;

    @BeforeEach
    void setUp() {
        provider.reset();
    }

    private int onHand(String sku) {
        return jdbc.sql("SELECT SUM(i.on_hand) FROM inventory i JOIN product_variant v ON v.id = i.variant_id WHERE v.sku = :s")
                .param("s", sku).query(Integer.class).single();
    }

    private String one(String sql, String number) {
        return jdbc.sql(sql).param("n", number).query(String.class).single();
    }

    @Test
    void aCustomerSeesOnlyTheirOwnOrdersWithTimelineAndShipments() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "80.00", 5);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.signUp(customer, jdbc, email);
        String number = OrderTestSupport.buy(mvc, customer, json, shoe.sku(), email);

        long orderId = jdbc.sql("SELECT id FROM customer_order WHERE order_number = :n").param("n", number)
                .query(Long.class).single();
        long itemId = jdbc.sql("SELECT id FROM order_item WHERE order_id = :o").param("o", orderId).query(Long.class).single();
        tx.executeWithoutResult(s -> shipments.record(orderId, "CANADA_POST", "7023111122223333", null, Map.of(itemId, 1),
                Instant.now()));

        customer.perform(get("/api/v1/account/orders")).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].orderNumber").value(number))
                .andExpect(jsonPath("$.items[0].firstItem").value(org.hamcrest.Matchers.endsWith("Order Runner")));
        customer.perform(get("/api/v1/account/orders/" + number)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.cancellable").value(true))
                .andExpect(jsonPath("$.invoiceAvailable").value(true))
                .andExpect(jsonPath("$.items[0].productSlug").value(shoe.slug()))
                .andExpect(jsonPath("$.history[?(@.status == 'CONFIRMED')].field").value("ORDER"))
                .andExpect(jsonPath("$.shipments[0].carrierName").value("Canada Post"))
                .andExpect(jsonPath("$.shipments[0].trackingUrl").value(org.hamcrest.Matchers.startsWith(
                        "https://www.canadapost-postescanada.ca/")))
                .andExpect(jsonPath("$.shipments[0].items[0].quantity").value(1));

        // Another account (and a guest) get 404 for the same order number.
        Browser other = new Browser(mvc);
        AuthTestSupport.signUp(other, jdbc, newEmail());
        other.perform(get("/api/v1/account/orders/" + number)).andExpect(status().isNotFound());
        other.perform(get("/api/v1/account/orders/" + number + "/invoice")).andExpect(status().isNotFound());
        other.perform(post("/api/v1/account/orders/" + number + "/cancel")).andExpect(status().isNotFound());
        other.perform(get("/api/v1/account/orders")).andExpect(jsonPath("$.total").value(0));
        new Browser(mvc).perform(get("/api/v1/account/orders")).andExpect(status().isUnauthorized());
    }

    @Test
    void cancellingAPaidOrderPutsStockBackAndRefundsInFull() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "80.00", 5);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.signUp(customer, jdbc, email);
        String number = OrderTestSupport.buy(mvc, customer, json, shoe.sku(), email);
        assertThat(onHand(shoe.sku())).isEqualTo(4);

        customer.perform(post("/api/v1/account/orders/" + number + "/cancel")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.paymentStatus").value("REFUNDED"))
                .andExpect(jsonPath("$.cancellable").value(false));
        assertThat(onHand(shoe.sku())).isEqualTo(5);
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_message WHERE kind = 'PAYMENT_REFUND' AND recipient = :r")
                .param("r", "pi_" + number).query(Integer.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_message WHERE subject = :s")
                .param("s", "Order " + number + " cancelled").query(Integer.class).single()).isEqualTo(1);
        assertThat(one("""
                SELECT h.user_id::TEXT FROM order_status_history h JOIN customer_order o ON o.id = h.order_id
                WHERE o.order_number = :n AND h.to_status = 'CANCELLED'""", number)).isNotNull();

        // Twice is refused, and the stock is not put back twice.
        customer.perform(post("/api/v1/account/orders/" + number + "/cancel")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_CANCELLABLE"));
        assertThat(onHand(shoe.sku())).isEqualTo(5);
    }

    @Test
    void aPackedOrderCannotBeCancelled() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "80.00", 5);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.signUp(customer, jdbc, email);
        String number = OrderTestSupport.buy(mvc, customer, json, shoe.sku(), email);
        jdbc.sql("UPDATE customer_order SET status = 'PACKED' WHERE order_number = :n").param("n", number).update();
        customer.perform(post("/api/v1/account/orders/" + number + "/cancel")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("This order can no longer be cancelled: it has been packed."));
    }

    @Test
    void cancellingBeforePaymentReleasesTheHoldAndALatePaymentIsRefunded() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "80.00", 5);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.signUp(customer, jdbc, email);
        customer.perform(post("/api/v1/cart/items").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"%s\",\"quantity\":1}".formatted(shoe.sku()))).andExpect(status().isOk());
        String number = json.readTree(customer.perform(post("/api/v1/checkout")
                        .header("Idempotency-Key", java.util.UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(OrderTestSupport.ONTARIO.formatted(email)))
                .andReturn().getResponse().getContentAsString()).get("orderNumber").asText();

        customer.perform(post("/api/v1/account/orders/" + number + "/cancel")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(jdbc.sql("""
                SELECT SUM(i.reserved) FROM inventory i JOIN product_variant v ON v.id = i.variant_id WHERE v.sku = :s""")
                .param("s", shoe.sku()).query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_message WHERE kind = 'PAYMENT_CANCEL' AND subject = :n")
                .param("n", number).query(Integer.class).single()).isEqualTo(1);

        // The payment was already on its way and succeeds anyway: refunded automatically.
        mvc.perform(post("/api/v1/payments/stripe/webhook").contentType(MediaType.APPLICATION_JSON)
                .header("Stripe-Signature", FakePaymentProvider.SIGNATURE)
                .content(FakePaymentProvider.event("evt_late_" + number, "payment_intent.succeeded", "pi_" + number)))
                .andExpect(status().isOk());
        assertThat(one("SELECT status || '/' || payment_status FROM customer_order WHERE order_number = :n", number))
                .isEqualTo("CANCELLED/REFUNDED");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_message WHERE kind = 'PAYMENT_REFUND' AND recipient = :r")
                .param("r", "pi_" + number).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void aGuestTracksTheirOrderWithNumberAndEmailAndDownloadsTheInvoice() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "129.99", 5);
        Browser guest = new Browser(mvc);
        String email = newEmail();
        String number = OrderTestSupport.buy(mvc, guest, json, shoe.sku(), email);
        limiter.reset(OrderTrackingController.TRACK_PER_IP, guest.ip());

        Browser stranger = new Browser(mvc);
        stranger.perform(post("/api/v1/orders/track").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderNumber\":\"%s\",\"email\":\"wrong@example.com\"}".formatted(number)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("We couldn't find an order with that number and email. Check both and try again."));
        stranger.perform(post("/api/v1/orders/track").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderNumber\":\"BS-ZZZZZZZZ\",\"email\":\"%s\"}".formatted(email)))
                .andExpect(status().isNotFound());

        String request = "{\"orderNumber\":\" %s \",\"email\":\"%s\"}".formatted(number.toLowerCase(), email.toUpperCase());
        stranger.perform(post("/api/v1/orders/track").contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderNumber").value(number))
                .andExpect(jsonPath("$.total").value(146.89)); // 129.99 + HST 13% (16.90), free delivery

        byte[] pdf = stranger.perform(post("/api/v1/orders/track/invoice").contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"invoice-" + number + ".pdf\""))
                .andReturn().getResponse().getContentAsByteArray();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            String text = new PDFTextStripper().getText(doc);
            assertThat(text).contains("INVOICE", "INV-" + number, "GST/HST 000000000 RT0001", "Sam Lee",
                    "HST 13%", "$16.90", "$146.89", "1 King St W", "Order Runner");
        }
    }

    @Test
    void orderTrackingIsRateLimited() throws Exception {
        Browser stranger = new Browser(mvc);
        limiter.reset(OrderTrackingController.TRACK_PER_IP, stranger.ip());
        String body = "{\"orderNumber\":\"BS-AAAAAAAA\",\"email\":\"nobody@example.com\"}";
        for (int i = 0; i < 10; i++) {
            stranger.perform(post("/api/v1/orders/track").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isNotFound());
        }
        stranger.perform(post("/api/v1/orders/track").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isTooManyRequests());
        limiter.reset(OrderTrackingController.TRACK_PER_IP, stranger.ip());
    }

    @Test
    void anUnpaidOrderHasNoInvoice() throws Exception {
        Shoe shoe = OrderTestSupport.shoe(fx, jdbc, "80.00", 5);
        Browser customer = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.signUp(customer, jdbc, email);
        customer.perform(post("/api/v1/cart/items").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"%s\",\"quantity\":1}".formatted(shoe.sku()))).andExpect(status().isOk());
        String number = json.readTree(customer.perform(post("/api/v1/checkout")
                        .header("Idempotency-Key", java.util.UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(OrderTestSupport.ONTARIO.formatted(email)))
                .andReturn().getResponse().getContentAsString()).get("orderNumber").asText();
        customer.perform(get("/api/v1/account/orders/" + number)).andExpect(jsonPath("$.invoiceAvailable").value(false));
        customer.perform(get("/api/v1/account/orders/" + number + "/invoice")).andExpect(status().isNotFound());
    }
}
