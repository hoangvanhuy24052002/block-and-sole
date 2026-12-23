package com.blockandsole.cart;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.auth.AuthTestSupport;
import com.blockandsole.catalog.CatalogueFixtures;
import java.awt.Color;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.hamcrest.Matchers;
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

@IntegrationTest
@Import(CatalogueFixtures.class)
class CartTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired CatalogueFixtures fx;
    @Autowired ObjectMapper json;
    @Autowired CartService carts;

    long productId;
    long colourId;
    /** Sizes 9 (sold out), 10 (2 left), 11 (12 left) of the white colour. */
    List<String> white;
    /** Same sizes of a second colour, on sale. */
    List<String> black;

    @BeforeEach
    void setUp() {
        String brandSlug = CatalogueFixtures.unique("brand");
        long brand = fx.brand(brandSlug, "Brand " + brandSlug);
        fx.category("men", "Men");
        long category = fx.category("men/" + CatalogueFixtures.unique("cat"), "Bag test");
        productId = fx.product(CatalogueFixtures.unique("bag"), "Bag Runner", brand, "MEN", category, "x");
        colourId = fx.colourway(productId, "Cloud", "white", "120.00", null, 0);
        fx.sizes(colourId, 0, 2, 12);
        fx.primaryImage(colourId, Color.WHITE);
        long blackId = fx.colourway(productId, "Night", "black", "120.00", "90.00", 1);
        fx.sizes(blackId, 5, 5, 5);
        fx.primaryImage(blackId, Color.BLACK);
        fx.publish(productId);
        white = skus(colourId);
        black = skus(blackId);
    }

    private List<String> skus(long colour) {
        return jdbc.sql("SELECT sku FROM product_variant WHERE colourway_id = :id ORDER BY size_sort")
                .param("id", colour).query(String.class).list();
    }

    private ResultActions add(Browser browser, String sku, int quantity) throws Exception {
        return browser.perform(post("/api/v1/cart/items").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"%s\",\"quantity\":%d}".formatted(sku, quantity)));
    }

    private ResultActions update(Browser browser, long id, String body) throws Exception {
        return browser.perform(patch("/api/v1/cart/items/" + id).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode cart(Browser browser) throws Exception {
        return json.readTree(browser.perform(get("/api/v1/cart")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    @Test
    void aGuestBagLivesInAnHttpOnlyCookieAndOnlyItsHashIsStored() throws Exception {
        Browser guest = new Browser(mvc);
        guest.perform(get("/api/v1/cart")).andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(0))
                .andExpect(header().doesNotExist("Set-Cookie")); // reading never creates a bag

        add(guest, white.get(2), 2).andExpect(status().isOk())
                .andExpect(header().string("Set-Cookie", Matchers.allOf(Matchers.containsString("BSCART="),
                        Matchers.containsString("HttpOnly"), Matchers.containsString("SameSite=Lax"),
                        Matchers.containsString("Path=/api"))))
                .andExpect(jsonPath("$.itemCount").value(2))
                .andExpect(jsonPath("$.subtotal").value(240.00))
                .andExpect(jsonPath("$.items[0].size").value("11"))
                .andExpect(jsonPath("$.items[0].state").value("AVAILABLE"))
                .andExpect(jsonPath("$.items[0].image.alt").value("Test shoe, side view"))
                .andExpect(jsonPath("$.readyForCheckout").value(true));

        String value = guest.cookie(GuestCartCookie.NAME).getValue();
        assertThat(jdbc.sql("SELECT count(*) FROM cart WHERE guest_token_hash = :h")
                .param("h", GuestCartCookie.hash(value)).query(Integer.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM cart WHERE guest_token_hash = :v")
                .param("v", value).query(Integer.class).single()).isZero();

        // Another visitor does not see it.
        assertThat(cart(new Browser(mvc)).get("itemCount").asInt()).isZero();
    }

    @Test
    void quantitiesAreCappedAtTenAndAtTheStockLeft() throws Exception {
        Browser guest = new Browser(mvc);
        add(guest, white.get(0), 1).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUT_OF_STOCK"));
        add(guest, white.get(1), 3).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUT_OF_STOCK"));
        add(guest, white.get(1), 2).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].remaining").value(2))
                .andExpect(jsonPath("$.items[0].maxQuantity").value(2));
        add(guest, white.get(1), 1).andExpect(status().isConflict()); // 3 in total, 2 left
        add(guest, white.get(2), 10).andExpect(status().isOk());
        add(guest, white.get(2), 1).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LIMIT_REACHED"));
        add(guest, white.get(2), 11).andExpect(status().isBadRequest());
        add(guest, "NO-SUCH-SKU", 1).andExpect(status().isNotFound());
    }

    @Test
    void changesSizeColourAndQuantityAndSavesForLater() throws Exception {
        Browser guest = new Browser(mvc);
        JsonNode bag = json.readTree(add(guest, white.get(2), 1).andReturn().getResponse().getContentAsString());
        long id = bag.at("/items/0/id").asLong();

        update(guest, id, "{\"quantity\":3}").andExpect(status().isOk()).andExpect(jsonPath("$.itemCount").value(3));
        // A different colour (on sale) of the same product.
        update(guest, id, "{\"sku\":\"%s\"}".formatted(black.get(0))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].colourway").value("Night"))
                .andExpect(jsonPath("$.items[0].unitPrice").value(90.00))
                .andExpect(jsonPath("$.savings").value(90.00))
                .andExpect(jsonPath("$.subtotal").value(270.00));
        // Not enough of size 10 in white for 3.
        update(guest, id, "{\"sku\":\"%s\"}".formatted(white.get(1))).andExpect(status().isConflict());

        update(guest, id, "{\"savedForLater\":true}").andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.savedForLater[0].id").value(id))
                .andExpect(jsonPath("$.itemCount").value(0))
                .andExpect(jsonPath("$.subtotal").value(0));
        update(guest, id, "{\"savedForLater\":false}").andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(3));

        // Another visitor's line answers 404, like a missing one.
        Browser other = new Browser(mvc);
        add(other, white.get(2), 1);
        update(other, id, "{\"quantity\":1}").andExpect(status().isNotFound());
        other.perform(delete("/api/v1/cart/items/" + id)).andExpect(status().isNotFound());

        guest.perform(delete("/api/v1/cart/items/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(0));
    }

    @Test
    void explainsPriceAndStockChangesAndProductsTakenOffSale() throws Exception {
        Browser guest = new Browser(mvc);
        add(guest, white.get(2), 2);
        add(guest, white.get(1), 2);

        jdbc.sql("UPDATE colourway SET sale_price = 99.99 WHERE id = :id").param("id", colourId).update();
        jdbc.sql("UPDATE inventory SET on_hand = 1 WHERE variant_id = (SELECT id FROM product_variant WHERE sku = :s)")
                .param("s", white.get(1)).update();
        JsonNode bag = cart(guest);
        JsonNode ten = bag.at("/items/0");
        assertThat(ten.get("priceSeen").decimalValue()).isEqualByComparingTo("120.00");
        assertThat(ten.get("unitPrice").decimalValue()).isEqualByComparingTo("99.99");
        assertThat(ten.get("state").asString()).isEqualTo("NOT_ENOUGH_STOCK");
        assertThat(ten.get("maxQuantity").asInt()).isEqualTo(1);
        assertThat(bag.get("readyForCheckout").asBoolean()).isFalse();
        // Lowering the quantity is always allowed, and the line then shows the new price as seen.
        update(guest, ten.get("id").asLong(), "{\"quantity\":1}").andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].priceSeen").value(99.99))
                .andExpect(jsonPath("$.items[0].state").value("AVAILABLE"));

        jdbc.sql("UPDATE product SET status = 'DISCONTINUED' WHERE id = :id").param("id", productId).update();
        bag = cart(guest);
        assertThat(bag.at("/items/0/state").asString()).isEqualTo("UNAVAILABLE");
        assertThat(bag.at("/items/0/slug").isValueNode()).isFalse(); // left out
        assertThat(bag.at("/items/0/unitPrice").isValueNode()).isFalse();
        assertThat(bag.get("subtotal").decimalValue()).isZero();
    }

    @Test
    void signingInCombinesTheGuestBagIntoTheAccountBag() throws Exception {
        String email = newEmail();
        Browser device1 = new Browser(mvc);
        long userId = AuthTestSupport.signUp(device1, jdbc, email);
        add(device1, white.get(2), 8).andExpect(status().isOk());
        add(device1, black.get(0), 1).andExpect(status().isOk());

        Browser device2 = new Browser(mvc);
        add(device2, white.get(2), 5).andExpect(status().isOk());
        add(device2, black.get(1), 2).andExpect(status().isOk());
        String guestHash = GuestCartCookie.hash(device2.cookie(GuestCartCookie.NAME).getValue());

        AuthTestSupport.login(device2, email, AuthTestSupport.PASSWORD, false);
        assertThat(device2.cookie(GuestCartCookie.NAME)).isNull(); // cookie cleared
        JsonNode bag = cart(device2);
        assertThat(bag.get("items")).hasSize(3);
        assertThat(bag.get("itemCount").asInt()).isEqualTo(10 + 1 + 2); // 8 + 5 capped at 10
        assertThat(bag.get("notice").asString()).isEqualTo("MERGE_CAPPED");
        assertThat(jdbc.sql("SELECT count(*) FROM cart WHERE guest_token_hash = :h").param("h", guestHash)
                .query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM cart WHERE user_id = :u").param("u", userId)
                .query(Integer.class).single()).isEqualTo(1);

        // The notice is shown until dismissed, and device 1 sees the same bag.
        device2.perform(post("/api/v1/cart/notice/dismiss")).andExpect(jsonPath("$.notice").doesNotExist());
        assertThat(cart(device1).get("itemCount").asInt()).isEqualTo(13);

        // After signing out the visitor has an empty guest bag again.
        device2.perform(post("/api/v1/auth/logout")).andExpect(status().isNoContent());
        assertThat(cart(device2).get("itemCount").asInt()).isZero();
    }

    @Test
    void movesASavedSizeFromTheWishlistToTheBag() throws Exception {
        Browser customer = new Browser(mvc);
        AuthTestSupport.signUp(customer, jdbc, newEmail());
        String style = jdbc.sql("SELECT style_code FROM colourway WHERE id = :id").param("id", colourId)
                .query(String.class).single();
        JsonNode list = json.readTree(customer.perform(post("/api/v1/wishlist/items").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"styleCode\":\"%s\",\"sku\":\"%s\"}".formatted(style, white.get(2))))
                .andReturn().getResponse().getContentAsString());
        long withSize = list.at("/items/0/id").asLong();
        customer.perform(post("/api/v1/wishlist/items").contentType(MediaType.APPLICATION_JSON)
                .content("{\"styleCode\":\"%s\"}".formatted(style)));
        long withoutSize = json.readTree(customer.perform(get("/api/v1/wishlist")).andReturn().getResponse()
                .getContentAsString()).at("/items/0/id").asLong();

        customer.perform(post("/api/v1/wishlist/items/" + withoutSize + "/move-to-bag")).andExpect(status().isConflict());
        customer.perform(post("/api/v1/wishlist/items/" + withSize + "/move-to-bag")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1));
        assertThat(cart(customer).at("/items/0/sku").asString()).isEqualTo(white.get(2));
    }

    @Test
    void guestBagsUnusedForThirtyDaysAreDeleted() throws Exception {
        Browser guest = new Browser(mvc);
        add(guest, white.get(2), 1);
        String hash = GuestCartCookie.hash(guest.cookie(GuestCartCookie.NAME).getValue());
        jdbc.sql("UPDATE cart SET updated_at = :t WHERE guest_token_hash = :h")
                .param("t", Timestamp.from(Instant.now().minus(31, ChronoUnit.DAYS))).param("h", hash).update();
        assertThat(carts.deleteStaleGuestCarts()).isGreaterThanOrEqualTo(1);
        assertThat(cart(guest).get("itemCount").asInt()).isZero();
    }

    @Test
    void aShoeWhoseBrandWasTurnedOffCannotBeBought() throws Exception {
        Browser guest = new Browser(mvc);
        add(guest, white.get(2), 1).andExpect(status().isOk());
        jdbc.sql("UPDATE brand SET active = FALSE WHERE id = (SELECT brand_id FROM product WHERE id = :p)").param("p", productId).update();
        JsonNode bag = cart(guest);
        assertThat(bag.at("/items/0/state").asString()).isEqualTo("UNAVAILABLE");
        assertThat(bag.get("readyForCheckout").asBoolean()).isFalse();
        assertThat(bag.get("subtotal").asDouble()).isZero();
        assertThat(bag.get("estimatedTotal").asDouble()).isZero();
        add(new Browser(mvc), white.get(2), 1).andExpect(status().is4xxClientError());
        guest.perform(post("/api/v1/checkout").header("Idempotency-Key", java.util.UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(com.blockandsole.order.OrderTestSupport.ONTARIO.formatted("brand-off@example.com")))
                .andExpect(status().is4xxClientError());
        // Turned on again: everything is back.
        jdbc.sql("UPDATE brand SET active = TRUE WHERE id = (SELECT brand_id FROM product WHERE id = :p)").param("p", productId).update();
        assertThat(cart(guest).get("readyForCheckout").asBoolean()).isTrue();
    }

    /** Phone companies put many customers behind one address, so a busy hour must not lock them out. */
    @Test
    void manyShoppersBehindOneAddressCanAllStartABag() throws Exception {
        String shared = "203.0.113.77";
        for (int i = 0; i < 60; i++) {
            add(new Browser(mvc, shared), white.get(2), 1).andExpect(status().isOk());
        }
    }

    @Test
    void aMadeUpBagCookieIsReplacedSoTheNewBagLimitCounts() throws Exception {
        String madeUp = "A".repeat(43);
        Browser guest = new Browser(mvc);
        guest.perform(post("/api/v1/cart/items").cookie(new jakarta.servlet.http.Cookie(GuestCartCookie.NAME, madeUp))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"sku\":\"%s\",\"quantity\":1}".formatted(white.get(2))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.itemCount").value(1));
        assertThat(guest.cookie(GuestCartCookie.NAME)).isNotNull();
        assertThat(guest.cookie(GuestCartCookie.NAME).getValue()).isNotEqualTo(madeUp);
        assertThat(cart(guest).get("itemCount").asInt()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM cart WHERE guest_token_hash = :h").param("h", GuestCartCookie.hash(madeUp))
                .query(Integer.class).single()).isZero();
    }
}
