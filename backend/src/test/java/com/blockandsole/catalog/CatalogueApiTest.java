package com.blockandsole.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.IntegrationTest;
import com.blockandsole.TestImages;
import com.blockandsole.catalog.ProductImageService.NewImage;
import com.blockandsole.shared.storage.ImageRejectedException;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

@IntegrationTest
@Import(CatalogueFixtures.class)
class CatalogueApiTest {

    @Autowired MockMvc mvc;
    @Autowired CatalogueFixtures fx;
    @Autowired ProductImageService images;
    @Autowired JdbcClient jdbc;

    String brandSlug;
    long brandId;
    long categoryId;
    String categoryPath;

    @BeforeEach
    void setUp() {
        brandSlug = CatalogueFixtures.unique("brand");
        brandId = fx.brand(brandSlug, "Brand " + brandSlug);
        fx.category("men", "Men");
        categoryPath = "men/" + CatalogueFixtures.unique("cat");
        categoryId = fx.category(categoryPath, "Test running");
    }

    @Test
    void publishingWithoutAPrimaryImageIsRefused() {
        long product = fx.product(CatalogueFixtures.unique("p"), "No Image Runner", brandId, "MEN", categoryId, "x");
        long colour = fx.colourway(product, "Black", "black", "120.00", null, 0);
        fx.sizes(colour, 5, 5, 5);

        assertThatThrownBy(() -> fx.publish(product))
                .hasMessageContaining("Black: add a ready primary image with alt text");
    }

    @Test
    void aRenamedNonImageFileIsRefusedAndNothingIsSaved() {
        long product = fx.product(CatalogueFixtures.unique("p"), "Renamed File", brandId, "MEN", categoryId, "x");
        long colour = fx.colourway(product, "Black", "black", "120.00", null, 0);
        byte[] fake = "MZ executable pretending to be shoe.png".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> images.add(colour, fake,
                new NewImage("MAIN", "alt", true, 0, "test", "test", null, true, "test")))
                .isInstanceOf(ImageRejectedException.class);
        assertThat(jdbc.sql("SELECT count(*) FROM product_image WHERE colourway_id = :c").param("c", colour)
                .query(Integer.class).single()).isZero();
    }

    @Test
    void twoSimultaneousPrimaryUploadsLeaveExactlyOnePrimary() throws Exception {
        long product = fx.product(CatalogueFixtures.unique("p"), "Race Shoe", brandId, "MEN", categoryId, "x");
        long colour = fx.colourway(product, "White", "white", "120.00", null, 0);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Callable<Long>> uploads = new ArrayList<>();
        for (Color c : new Color[] {Color.RED, Color.BLUE}) {
            uploads.add(() -> {
                start.await();
                return images.add(colour, TestImages.png(1200, 1200, c),
                        new NewImage("MAIN", "alt", true, 0, "test", "test", null, true, "test"));
            });
        }
        List<Future<Long>> results = uploads.stream().map(pool::submit).toList();
        start.countDown();
        for (Future<Long> f : results) {
            f.get();
        }
        pool.shutdown();

        assertThat(jdbc.sql("SELECT count(*) FROM product_image WHERE colourway_id = :c AND is_primary AND deleted_at IS NULL")
                .param("c", colour).query(Integer.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM product_image WHERE colourway_id = :c").param("c", colour)
                .query(Integer.class).single()).isEqualTo(2);
    }

    @Test
    void aNewlyPublishedShoeAppearsOnTheNextLoad() throws Exception {
        String slug = CatalogueFixtures.unique("fresh");
        mvc.perform(get("/api/v1/products").param("category", categoryPath))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0)); // now cached

        long product = fx.product(slug, "Fresh Pair", brandId, "MEN", categoryId, "x");
        long colour = fx.colourway(product, "Bone", "white", "99.00", null, 0);
        fx.sizes(colour, 3, 3, 3);
        fx.primaryImage(colour, Color.WHITE);
        fx.publish(product);

        mvc.perform(get("/api/v1/products").param("category", categoryPath))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].slug").value(slug))
                .andExpect(jsonPath("$.items[0].image.url").value(containsString("/media/products/" + slug)))
                .andExpect(jsonPath("$.items[0].image.srcSet").value(containsString("640w")))
                .andExpect(jsonPath("$.items[0].image.width").value(1200));
        mvc.perform(get("/api/v1/navigation"))
                .andExpect(jsonPath("$.departments[?(@.path == 'men')].children[*].path", hasItem(categoryPath)));
    }

    @Test
    void colourFilterShowsTheMatchingColourwayAndFacetsCountProducts() throws Exception {
        String slug = CatalogueFixtures.unique("duo");
        long product = fx.product(slug, "Duo Court", brandId, "MEN", categoryId, "Leather court shoe");
        long black = fx.colourway(product, "Black", "black", "130.00", null, 0);
        long red = fx.colourway(product, "Red", "red", "130.00", "97.50", 1);
        fx.sizes(black, 0, 4, 9);
        fx.sizes(red, 2, 2, 2);
        fx.primaryImage(black, Color.BLACK);
        fx.primaryImage(red, Color.RED);
        fx.publish(product);

        mvc.perform(get("/api/v1/products").param("category", categoryPath))
                .andExpect(jsonPath("$.items[0].colourway").value("Black"))
                .andExpect(jsonPath("$.items[0].colourCount").value(2))
                .andExpect(jsonPath("$.facets.colours[*].value", hasItem("red")))
                .andExpect(jsonPath("$.facets.onSale").value(1));

        mvc.perform(get("/api/v1/products").param("category", categoryPath).param("colour", "red"))
                .andExpect(jsonPath("$.items[0].colourway").value("Red"))
                .andExpect(jsonPath("$.items[0].price").value(97.50))
                .andExpect(jsonPath("$.items[0].discountPercent").value(25))
                // The colour facet ignores its own filter, so black is still offered.
                .andExpect(jsonPath("$.facets.colours[*].value", hasItem("black")));

        mvc.perform(get("/api/v1/products").param("category", categoryPath).param("brand", brandSlug)
                        .param("size", "US_M:9").param("available", "true"))
                .andExpect(jsonPath("$.items[0].colourway").value("Red")); // black size 9 is sold out
    }

    @Test
    void productPageAndLiveStockShowSoldOutAndLowStockTruthfully() throws Exception {
        String slug = CatalogueFixtures.unique("detail");
        long product = fx.product(slug, "Detail Runner", brandId, "MEN", categoryId, "A runner.");
        long colour = fx.colourway(product, "Navy", "navy", "150.00", null, 0);
        fx.sizes(colour, 0, 3, 20);
        fx.primaryImage(colour, Color.BLUE);
        fx.publish(product);

        mvc.perform(get("/api/v1/products/" + slug))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.colourways[0].images[0].alt").value("Test shoe, side view"))
                .andExpect(jsonPath("$.colourways[0].variants.length()").value(3))
                .andExpect(jsonPath("$.breadcrumbs[1].href").value("/men"));

        mvc.perform(get("/api/v1/products/" + slug + "/availability"))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.skus[?(@.state == 'SOLD_OUT')]").isNotEmpty())
                .andExpect(jsonPath("$.skus[?(@.state == 'LOW')].remaining", hasItem(3)))
                // In-stock sizes carry no count: "Only N left" appears only for low stock.
                .andExpect(jsonPath("$.skus[?(@.state == 'IN_STOCK')]").isNotEmpty())
                .andExpect(jsonPath("$.skus[?(@.state == 'IN_STOCK')].remaining").isEmpty());
    }

    @Test
    void draftProductsAreNotVisible() throws Exception {
        String slug = CatalogueFixtures.unique("draft");
        long product = fx.product(slug, "Hidden Draft", brandId, "MEN", categoryId, "x");
        long colour = fx.colourway(product, "Grey", "grey", "80.00", null, 0);
        fx.primaryImage(colour, Color.GRAY);

        mvc.perform(get("/api/v1/products/" + slug)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mvc.perform(get("/api/v1/products").param("category", categoryPath))
                .andExpect(jsonPath("$.items[*].slug", not(hasItem(slug))));
    }

    @Test
    void searchToleratesTyposAndRecordsTheQuery() throws Exception {
        String slug = CatalogueFixtures.unique("search");
        long product = fx.product(slug, "Glacierstride Trail", brandId, "MEN", categoryId, "Waterproof trail shoe");
        long colour = fx.colourway(product, "Moss", "green", "180.00", null, 0);
        fx.sizes(colour, 5, 5, 5);
        fx.primaryImage(colour, Color.GREEN);
        fx.publish(product);

        mvc.perform(get("/api/v1/search").param("q", "glaciestride"))
                .andExpect(jsonPath("$.items[0].slug").value(slug))
                .andExpect(jsonPath("$.search.query").value("glaciestride"));
        mvc.perform(get("/api/v1/search").param("q", "Glacierstride  TRAIL"))
                .andExpect(jsonPath("$.items[0].slug").value(slug));
        mvc.perform(get("/api/v1/search/suggest").param("q", "glacier"))
                .andExpect(jsonPath("$.products[0].slug").value(slug));
        assertThat(jdbc.sql("SELECT search_count FROM search_query_stat WHERE query = 'glaciestride'")
                .query(Long.class).single()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void noResultsOffersADidYouMean() throws Exception {
        mvc.perform(get("/api/v1/search").param("q", "zzqxw nothing"))
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.search.popular").isArray());
    }

    @Test
    void invalidFiltersReturnFieldErrors() throws Exception {
        mvc.perform(get("/api/v1/products").param("colour", "chartreuse").param("pageSize", "500").param("sort", "x"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[*].field", hasItem("colour")))
                .andExpect(jsonPath("$.errors[*].field", hasItem("pageSize")))
                .andExpect(jsonPath("$.errors[*].field", hasItem("sort")));
    }

    @Test
    void unknownCategoryIs404() throws Exception {
        mvc.perform(get("/api/v1/products").param("category", "men/does-not-exist"))
                .andExpect(status().isNotFound());
    }

    @Test
    void verifyImagesReportsAPublishedColourWhoseFileIsGone(@Autowired ImageVerifier verifier) throws Exception {
        String slug = CatalogueFixtures.unique("verify");
        long product = fx.product(slug, "Verify Me", brandId, "MEN", categoryId, "x");
        long colour = fx.colourway(product, "Sand", "beige", "90.00", null, 0);
        fx.sizes(colour, 1, 1, 1);
        long image = fx.primaryImage(colour, Color.ORANGE);
        fx.publish(product);
        assertThat(verifier.verify()).noneMatch(p -> p.product().equals(slug));

        String key = jdbc.sql("SELECT storage_key FROM product_image WHERE id = :id").param("id", image)
                .query(String.class).single();
        java.nio.file.Files.delete(java.nio.file.Path.of("target/test-media").resolve(key));
        assertThat(verifier.verify()).anyMatch(p -> p.product().equals(slug) && p.reason().contains("could not be loaded"));
    }

    @Test
    void sizeChartIsPublic() throws Exception {
        mvc.perform(get("/api/v1/size-chart"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[?(@.system == 'US_M' && @.label == '10')].eu", hasItem(44.0)));
    }

    /** I25: a search for a word never shares a saved list with "no search". */
    @Test
    void searchingForNullIsNotTheSameSavedListAsNoSearch() {
        var none = new org.springframework.util.LinkedMultiValueMap<String, String>();
        none.add("sort", "newest");
        var word = new org.springframework.util.LinkedMultiValueMap<>(none);
        word.add("q", "null");
        assertThat(ProductFilter.from(word).cacheKey()).isNotEqualTo(ProductFilter.from(none).cacheKey());
    }

    @Test
    void oneVisitorSearchingAgainAndAgainCountsOnce() throws Exception {
        String word = "zq" + java.util.UUID.randomUUID().toString().substring(0, 8);
        com.blockandsole.Browser visitor = new com.blockandsole.Browser(mvc);
        for (int i = 0; i < 4; i++) {
            visitor.perform(get("/api/v1/search").param("q", word)).andExpect(status().isOk());
        }
        new com.blockandsole.Browser(mvc).perform(get("/api/v1/search").param("q", word)).andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT search_count FROM search_query_stat WHERE query = :q").param("q", word)
                .query(Long.class).single()).isEqualTo(2);
    }
}
