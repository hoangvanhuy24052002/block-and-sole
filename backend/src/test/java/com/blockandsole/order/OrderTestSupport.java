package com.blockandsole.order;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.catalog.CatalogueFixtures;
import com.blockandsole.payment.FakePaymentProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.Color;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/** Places real orders through the bag, checkout and the (fake) payment webhook, for order and review tests. */
public final class OrderTestSupport {

    public static final String ONTARIO = """
            {"email":"%s","firstName":"Sam","lastName":"Lee","delivery":"STANDARD",
             "address":{"line1":"1 King St W","city":"Toronto","province":"ON","postalCode":"M5H 1A1"}}""";

    private OrderTestSupport() {
    }

    public record Shoe(long productId, String slug, String sku) {
    }

    /** A published shoe with {@code stock} pairs in its largest size. */
    public static Shoe shoe(CatalogueFixtures fx, JdbcClient jdbc, String price, int stock) {
        String brandSlug = CatalogueFixtures.unique("brand");
        long brand = fx.brand(brandSlug, "Brand " + brandSlug);
        fx.category("men", "Men");
        long category = fx.category("men/" + CatalogueFixtures.unique("cat"), "Order test");
        String slug = CatalogueFixtures.unique("os");
        long product = fx.product(slug, "Order Runner", brand, "MEN", category, "x");
        long colour = fx.colourway(product, "Cloud", "white", price, null, 0);
        fx.sizes(colour, 0, 0, stock);
        fx.primaryImage(colour, Color.WHITE);
        fx.publish(product);
        String sku = jdbc.sql("SELECT sku FROM product_variant WHERE colourway_id = :c ORDER BY size_sort DESC LIMIT 1")
                .param("c", colour).query(String.class).single();
        return new Shoe(product, slug, sku);
    }

    /** Adds the shoe to the browser's bag, checks out, and pays through a verified webhook. Returns the order number. */
    public static String buy(MockMvc mvc, Browser b, ObjectMapper json, String sku, String email) throws Exception {
        b.perform(post("/api/v1/cart/items").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"%s\",\"quantity\":1}".formatted(sku))).andExpect(status().isOk());
        String body = b.perform(post("/api/v1/checkout").header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(ONTARIO.formatted(email)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String number = json.readTree(body).get("orderNumber").asText();
        mvc.perform(post("/api/v1/payments/stripe/webhook").contentType(MediaType.APPLICATION_JSON)
                        .header("Stripe-Signature", FakePaymentProvider.SIGNATURE)
                        .content(FakePaymentProvider.event("evt_" + number, "payment_intent.succeeded", "pi_" + number)))
                .andExpect(status().isOk());
        return number;
    }
}
