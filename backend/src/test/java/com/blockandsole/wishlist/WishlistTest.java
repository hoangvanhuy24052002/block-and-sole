package com.blockandsole.wishlist;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.auth.AuthTestSupport;
import com.blockandsole.catalog.CatalogueFixtures;
import java.awt.Color;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

@IntegrationTest
@Import(CatalogueFixtures.class)
class WishlistTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired CatalogueFixtures fx;
    @Autowired ObjectMapper json;

    Browser customer;
    long customerId;
    String styleCode;
    long productId;
    List<String> skus;

    @BeforeEach
    void setUp() throws Exception {
        String brandSlug = CatalogueFixtures.unique("brand");
        long brand = fx.brand(brandSlug, "Brand " + brandSlug);
        fx.category("men", "Men");
        long category = fx.category("men/" + CatalogueFixtures.unique("cat"), "Wish running");
        productId = fx.product(CatalogueFixtures.unique("wish"), "Wish Runner", brand, "MEN", category, "x");
        long colour = fx.colourway(productId, "Cloud", "white", "140.00", null, 0);
        fx.sizes(colour, 0, 4, 4);
        fx.primaryImage(colour, Color.WHITE);
        fx.publish(productId);
        styleCode = jdbc.sql("SELECT style_code FROM colourway WHERE id = :id").param("id", colour).query(String.class).single();
        skus = jdbc.sql("SELECT sku FROM product_variant WHERE colourway_id = :id ORDER BY size_sort")
                .param("id", colour).query(String.class).list();
        customer = new Browser(mvc);
        customerId = AuthTestSupport.signUp(customer, jdbc, newEmail());
    }

    private ResultActions add(Browser browser, String style, String sku) throws Exception {
        String body = sku == null ? "{\"styleCode\":\"%s\"}".formatted(style)
                : "{\"styleCode\":\"%s\",\"sku\":\"%s\"}".formatted(style, sku);
        return browser.perform(post("/api/v1/wishlist/items").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test
    void savesAColourOrASizeOnceAndShowsTheirState() throws Exception {
        add(customer, styleCode, null).andExpect(status().isOk());
        add(customer, styleCode, null).andExpect(status().isOk()); // no duplicate
        add(customer, styleCode, skus.get(0)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                // Newest first; size 9 has no stock.
                .andExpect(jsonPath("$.items[0].size").value("9"))
                .andExpect(jsonPath("$.items[0].state").value("SIZE_SOLD_OUT"))
                .andExpect(jsonPath("$.items[1].state").value("AVAILABLE"))
                .andExpect(jsonPath("$.items[1].price").value(140.00))
                .andExpect(jsonPath("$.items[1].image.alt").value("Test shoe, side view"));
    }

    @Test
    void aProductTakenOffSaleStaysListedWithoutPriceOrLink() throws Exception {
        add(customer, styleCode, null).andExpect(status().isOk());
        jdbc.sql("UPDATE product SET status = 'ARCHIVED' WHERE id = :id").param("id", productId).update();
        customer.perform(get("/api/v1/wishlist"))
                .andExpect(jsonPath("$.items[0].state").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.items[0].name").value("Wish Runner"))
                .andExpect(jsonPath("$.items[0].slug").doesNotExist())
                .andExpect(jsonPath("$.items[0].price").doesNotExist());
        // Hidden products cannot be saved.
        add(customer, styleCode, skus.get(1)).andExpect(status().isNotFound());
    }

    @Test
    void customersSeeAndRemoveOnlyTheirOwnItems() throws Exception {
        long id = json.readTree(add(customer, styleCode, null).andReturn().getResponse().getContentAsString())
                .get("items").get(0).get("id").asLong();
        Browser other = new Browser(mvc);
        AuthTestSupport.signUp(other, jdbc, newEmail());
        other.perform(get("/api/v1/wishlist")).andExpect(jsonPath("$.items.length()").value(0));
        other.perform(delete("/api/v1/wishlist/items/" + id)).andExpect(status().isNotFound());

        customer.perform(delete("/api/v1/wishlist/items/" + id)).andExpect(status().isNoContent());
        customer.perform(get("/api/v1/wishlist")).andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void unknownProductsAndSizesFromOtherColoursAreRefused() throws Exception {
        add(customer, "NOPE-123", null).andExpect(status().isNotFound());
        add(customer, styleCode, "NOT-A-SKU").andExpect(status().isNotFound());
    }

    @Test
    void guestsMustSignIn() throws Exception {
        new Browser(mvc).perform(get("/api/v1/wishlist")).andExpect(status().isUnauthorized());
    }

    @Test
    void theListHasALimit() throws Exception {
        long wishlist = jdbc.sql("INSERT INTO wishlist (user_id) VALUES (:u) RETURNING id")
                .param("u", customerId).query(Long.class).single();
        for (int i = 0; i < WishlistService.MAX_ITEMS; i++) {
            long colour = fx.colourway(productId, "Colour " + i, "black", "100.00", null, i + 1);
            jdbc.sql("INSERT INTO wishlist_item (wishlist_id, colourway_id) VALUES (:w, :c)")
                    .param("w", wishlist).param("c", colour).update();
        }
        add(customer, styleCode, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LIMIT_REACHED"));
    }

    @Test
    void aShoeWhoseBrandWasTurnedOffCannotBeMovedToTheBag() throws Exception {
        long item = json.readTree(add(customer, styleCode, skus.get(1)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).at("/items/0/id").asLong();
        jdbc.sql("UPDATE brand SET active = FALSE WHERE id = (SELECT brand_id FROM product WHERE id = :p)").param("p", productId).update();
        customer.perform(get("/api/v1/wishlist")).andExpect(jsonPath("$.items[0].state").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.items[0].price").doesNotExist());
        customer.perform(post("/api/v1/wishlist/items/" + item + "/move-to-bag")).andExpect(status().is4xxClientError());
        add(customer, styleCode, null).andExpect(status().isNotFound());
    }
}
