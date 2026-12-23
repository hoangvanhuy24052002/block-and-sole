package com.blockandsole.seo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.IntegrationTest;
import com.blockandsole.catalog.CatalogueFixtures;
import java.awt.Color;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/** Page tags, sitemap, robots.txt and old-address redirects for crawlers (D115). */
@IntegrationTest
@Import(CatalogueFixtures.class)
class SeoTest {

    @Autowired MockMvc mvc;
    @Autowired CatalogueFixtures fx;
    @Autowired JdbcClient jdbc;
    @Autowired com.blockandsole.notification.MailSettings site;
    String base;

    String brandSlug;
    String brandName;
    long brandId;
    String categoryPath;
    long categoryId;
    String productSlug;
    long productId;

    @BeforeEach
    void setUp() {
        base = site.link("");
        brandSlug = CatalogueFixtures.unique("seo-brand");
        brandName = "Northline " + brandSlug.substring(brandSlug.length() - 8);
        brandId = fx.brand(brandSlug, brandName);
        fx.category("men", "Men");
        categoryPath = "men/" + CatalogueFixtures.unique("trail");
        categoryId = fx.category(categoryPath, "Trail");
        jdbc.sql("UPDATE category SET name_fr = 'Sentier' WHERE id = :id").param("id", categoryId).update();
        productSlug = CatalogueFixtures.unique("ridge-runner");
        productId = fx.product(productSlug, "Ridge <Runner>", brandId, "MEN", categoryId,
                "A **trail** shoe with a grippy sole. </script><script>alert(1)</script>");
        long black = fx.colourway(productId, "Black", "black", "140.00", "105.00", 0);
        fx.sizes(black, 3, 0, 0);
        fx.primaryImage(black, Color.BLACK);
        fx.publish(productId);
    }

    private String head(String path) throws Exception {
        return mvc.perform(get("/api/v1/seo/head").param("path", path))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/html"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test
    void productPagesGetTitleCanonicalAlternatesAndStructuredData() throws Exception {
        String html = head("/products/" + productSlug);
        assertThat(html)
                .contains("<title>" + brandName + " Ridge &lt;Runner&gt; | Block &amp; Sole</title>")
                .contains("<meta name=\"description\" content=\"A trail shoe with a grippy sole. &lt;/script&gt;")
                .contains("<link rel=\"canonical\" href=\"" + base + "/products/" + productSlug + "\"")
                .contains("hreflang=\"fr-CA\" href=\"" + base + "/fr/products/" + productSlug + "\"")
                .contains("hreflang=\"x-default\"")
                .contains("<meta property=\"og:type\" content=\"product\"")
                .contains("<script type=\"application/ld+json\" data-seo>")
                .contains("\"@type\":\"Product\"").contains("\"price\":\"105.00\"").contains("\"priceCurrency\":\"CAD\"")
                .contains("https://schema.org/InStock")
                .doesNotContain("noindex");
        // The description can never close the data block or the page's tags.
        String data = html.substring(html.indexOf("application/ld+json"));
        assertThat(data).doesNotContain("</script><script>").contains("\\u003c/script>");

        String french = head("/fr/products/" + productSlug);
        assertThat(french)
                .contains("<link rel=\"canonical\" href=\"" + base + "/fr/products/" + productSlug + "\"")
                .contains("<meta property=\"og:locale\" content=\"fr_CA\"");
    }

    @Test
    void listBrandAndFixedPagesHaveTheirOwnTitlesInBothLanguages() throws Exception {
        assertThat(head("/" + categoryPath)).contains("<title>Men&#39;s Trail | Block &amp; Sole</title>");
        assertThat(head("/fr/" + categoryPath + "/")).contains("<title>Sentier pour men | Block &amp; Sole</title>")
                .contains("href=\"" + base + "/fr/" + categoryPath + "\"");
        assertThat(head("/brands/" + brandSlug)).contains("<title>" + brandName + " | Block &amp; Sole</title>");
        assertThat(head("/fr/sale")).contains("<title>Soldes | Block &amp; Sole</title>");
        assertThat(head("/")).contains("<title>Sneakers and footwear for Canada | Block &amp; Sole</title>")
                .contains("href=\"" + base + "/\"");
    }

    @Test
    void privateAndUnknownPagesAreNotIndexed() throws Exception {
        assertThat(head("/account/orders")).contains("<meta name=\"robots\" content=\"noindex\"")
                .doesNotContain("canonical");
        assertThat(head("/fr/checkout")).contains("<title>Paiement | Block &amp; Sole</title>").contains("noindex");
        assertThat(head("/products/no-such-shoe")).contains("Page not found").contains("noindex");
        assertThat(head("/products/../../etc")).contains("noindex");
    }

    @Test
    void oldSlugsLeadToTheCurrentAddress() throws Exception {
        String renamed = CatalogueFixtures.unique("ridge-runner-2");
        jdbc.sql("UPDATE product SET slug = :s WHERE id = :id").param("s", renamed).param("id", productId).update();
        String newBrand = CatalogueFixtures.unique("northline");
        jdbc.sql("UPDATE brand SET slug = :s WHERE id = :id").param("s", newBrand).param("id", brandId).update();
        String newCategory = "men/" + CatalogueFixtures.unique("hiking");
        jdbc.sql("UPDATE category SET slug = :slug, path = :p WHERE id = :id")
                .param("slug", newCategory.substring(4)).param("p", newCategory).param("id", categoryId).update();

        mvc.perform(get("/api/v1/seo/redirect").param("path", "/fr/products/" + productSlug))
                .andExpect(status().isOk()).andExpect(jsonPath("$.path").value("/fr/products/" + renamed));
        mvc.perform(get("/api/v1/seo/redirect").param("path", "/brands/" + brandSlug))
                .andExpect(jsonPath("$.path").value("/brands/" + newBrand));
        mvc.perform(get("/api/v1/seo/redirect").param("path", "/" + categoryPath))
                .andExpect(jsonPath("$.path").value("/" + newCategory));
        mvc.perform(get("/api/v1/seo/redirect").param("path", "/products/" + renamed)).andExpect(status().isNotFound());

        // A second rename: the oldest address still leads to the newest.
        String third = CatalogueFixtures.unique("ridge-runner-3");
        jdbc.sql("UPDATE product SET slug = :s WHERE id = :id").param("s", third).param("id", productId).update();
        mvc.perform(get("/api/v1/seo/redirect").param("path", "/products/" + productSlug))
                .andExpect(jsonPath("$.path").value("/products/" + third));

        // Crawlers get the new address as canonical and an instant refresh.
        assertThat(head("/products/" + productSlug))
                .contains("<link rel=\"canonical\" href=\"" + base + "/products/" + third + "\"")
                .contains("<meta http-equiv=\"refresh\" content=\"0; url=" + base + "/products/" + third);
    }

    @Test
    void sitemapListsLivePagesInBothLanguagesAndRobotsPointsToIt() throws Exception {
        String xml = mvc.perform(get("/api/v1/seo/sitemap.xml"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/xml"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(xml)
                .contains("<loc>" + base + "/products/" + productSlug + "</loc>")
                .contains("<loc>" + base + "/fr/products/" + productSlug + "</loc>")
                .contains("<loc>" + base + "/" + categoryPath + "</loc>")
                .contains("<loc>" + base + "/brands/" + brandSlug + "</loc>")
                .contains("hreflang=\"fr-CA\"")
                .doesNotContain("/account").doesNotContain("/checkout");

        String robots = mvc.perform(get("/api/v1/seo/robots.txt"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(robots).contains("Disallow: /account\n").contains("Disallow: /fr/checkout\n")
                .contains("Sitemap: " + base + "/sitemap.xml");
    }

    /** I26: renamed, renamed back, then taken off sale: the address must not lead to itself. */
    @Test
    void anItemRenamedBackAndTurnedOffDoesNotRedirectToItself() throws Exception {
        String other = CatalogueFixtures.unique("ridge-runner-x");
        jdbc.sql("UPDATE product SET slug = :s WHERE id = :id").param("s", other).param("id", productId).update();
        jdbc.sql("UPDATE product SET slug = :s WHERE id = :id").param("s", productSlug).param("id", productId).update();
        jdbc.sql("UPDATE brand SET active = FALSE WHERE id = :id").param("id", brandId).update();

        mvc.perform(get("/api/v1/seo/redirect").param("path", "/products/" + productSlug)).andExpect(status().isNotFound());
        assertThat(head("/products/" + productSlug)).contains("Page not found").contains("noindex").doesNotContain("refresh");
        // The other old address leads to one that is gone too: not found, without going round.
        assertThat(head("/products/" + other)).contains("noindex");
    }

    @Test
    void aColourThatIsNotReleasedYetIsNotInStock() throws Exception {
        jdbc.sql("""
                        INSERT INTO product_release (colourway_id, release_at, purchase_limit)
                        SELECT id, now() + interval '3 days', 1 FROM colourway WHERE product_id = :p""").param("p", productId).update();
        assertThat(head("/products/" + productSlug)).contains("https://schema.org/PreOrder").doesNotContain("https://schema.org/InStock");
    }
}
