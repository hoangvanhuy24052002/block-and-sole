package com.blockandsole.review;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.TestImages;
import com.blockandsole.auth.AuthTestSupport;
import com.blockandsole.catalog.CatalogueFixtures;
import com.blockandsole.order.OrderTestSupport;
import com.blockandsole.order.OrderTestSupport.Shoe;
import com.blockandsole.payment.FakePaymentProvider;
import com.blockandsole.shared.ratelimit.RateLimiter;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/** Reviews and ratings end to end against PostgreSQL. */
@IntegrationTest
@Import(CatalogueFixtures.class)
class ReviewTest {

    static final String FIVE = """
            {"rating":5,"title":"Great pair","body":"Comfortable all day and they look sharp.","fit":"TRUE","size":"10"}""";
    static final String ONE = """
            {"rating":1,"title":"Fell apart","body":"The sole came loose after two weeks of light use.","fit":"SMALL"}""";

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired CatalogueFixtures fx;
    @Autowired ObjectMapper json;
    @Autowired FakePaymentProvider provider;
    @Autowired ReviewService reviews;
    @Autowired RateLimiter limiter;

    Shoe shoe;

    @BeforeEach
    void setUp() {
        provider.reset();
        shoe = OrderTestSupport.shoe(fx, jdbc, "80.00", 5);
    }

    private Browser customer() throws Exception {
        Browser b = new Browser(mvc);
        long id = AuthTestSupport.signUpVerified(b, jdbc, newEmail());
        limiter.reset(ReviewController.WRITE_PER_USER, String.valueOf(id));
        return b;
    }

    private long write(Browser b, String body) throws Exception {
        String out = b.perform(post("/api/v1/products/" + shoe.slug() + "/reviews").contentType(MediaType.APPLICATION_JSON)
                .content(body)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(out).get("id").asLong();
    }

    private String reviews() {
        return "/api/v1/products/" + shoe.slug() + "/reviews";
    }

    @Test
    void customersReviewOncePerProductAndNegativeReviewsStayVisible() throws Exception {
        Browser a = customer();
        Browser b = customer();
        write(a, FIVE);
        a.perform(post(reviews()).contentType(MediaType.APPLICATION_JSON).content(FIVE)).andExpect(status().isConflict());
        write(b, ONE);

        new Browser(mvc).perform(get(reviews())).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.summary.count").value(2))
                .andExpect(jsonPath("$.summary.average").value(3.0))
                .andExpect(jsonPath("$.summary.distribution[0].stars").value(5))
                .andExpect(jsonPath("$.summary.distribution[0].count").value(1))
                .andExpect(jsonPath("$.summary.distribution[4].count").value(1))
                .andExpect(jsonPath("$.summary.fit.small").value(1))
                .andExpect(jsonPath("$.summary.fit.trueToSize").value(1))
                .andExpect(jsonPath("$.items[0].author").value("Avery S."))
                .andExpect(jsonPath("$.canWrite").value(false));
        new Browser(mvc).perform(get(reviews()).param("sort", "lowest"))
                .andExpect(jsonPath("$.items[0].rating").value(1));
        new Browser(mvc).perform(get(reviews()).param("rating", "5"))
                .andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].title").value("Great pair"));
        new Browser(mvc).perform(get(reviews()).param("sort", "nonsense")).andExpect(status().isBadRequest());

        a.perform(get(reviews())).andExpect(jsonPath("$.myReview.title").value("Great pair"))
                .andExpect(jsonPath("$.canWrite").value(false));
        customer().perform(get(reviews())).andExpect(jsonPath("$.canWrite").value(true));
        // Guests read but cannot write.
        new Browser(mvc).perform(post(reviews()).contentType(MediaType.APPLICATION_JSON).content(FIVE))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void verifiedPurchaseComesOnlyFromADeliveredOrder() throws Exception {
        Browser buyer = new Browser(mvc);
        String email = newEmail();
        AuthTestSupport.signUpVerified(buyer, jdbc, email);
        String number = OrderTestSupport.buy(mvc, buyer, json, shoe.sku(), email);
        // A "verifiedPurchase" field in the request is ignored: the input has no such field.
        write(buyer, FIVE.replace("}", ",\"verifiedPurchase\":true}"));
        new Browser(mvc).perform(get(reviews())).andExpect(jsonPath("$.items[0].verifiedPurchase").value(false));

        jdbc.sql("UPDATE customer_order SET status = 'DELIVERED' WHERE order_number = :n").param("n", number).update();
        new Browser(mvc).perform(get(reviews())).andExpect(jsonPath("$.items[0].verifiedPurchase").value(true));

        Browser notBuyer = customer();
        write(notBuyer, ONE);
        new Browser(mvc).perform(get(reviews()).param("sort", "lowest"))
                .andExpect(jsonPath("$.items[0].verifiedPurchase").value(false));
    }

    @Test
    void onlyTheAuthorEditsOrDeletesAndOthersGet404() throws Exception {
        Browser author = customer();
        long id = write(author, FIVE);
        Browser other = customer();
        other.perform(put("/api/v1/reviews/" + id).contentType(MediaType.APPLICATION_JSON).content(ONE))
                .andExpect(status().isNotFound());
        other.perform(delete("/api/v1/reviews/" + id)).andExpect(status().isNotFound());

        author.perform(put("/api/v1/reviews/" + id).contentType(MediaType.APPLICATION_JSON).content(ONE))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rating").value(1));
        author.perform(put("/api/v1/reviews/" + id).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":6,\"title\":\"x\",\"body\":\"long enough body\"}"))
                .andExpect(status().isBadRequest());
        author.perform(delete("/api/v1/reviews/" + id)).andExpect(status().isNoContent());
        new Browser(mvc).perform(get(reviews())).andExpect(jsonPath("$.total").value(0));
    }

    @Test
    void helpfulVotesCountOncePerPersonAndNotOnYourOwn() throws Exception {
        Browser author = customer();
        long id = write(author, FIVE);
        author.perform(post("/api/v1/reviews/" + id + "/helpful")).andExpect(status().isConflict());
        Browser fan = customer();
        fan.perform(post("/api/v1/reviews/" + id + "/helpful")).andExpect(jsonPath("$.helpfulCount").value(1));
        fan.perform(post("/api/v1/reviews/" + id + "/helpful")).andExpect(jsonPath("$.helpfulCount").value(1));
        fan.perform(get(reviews())).andExpect(jsonPath("$.items[0].votedHelpful").value(true));
        customer().perform(post("/api/v1/reviews/" + id + "/helpful")).andExpect(jsonPath("$.helpfulCount").value(2));
        fan.perform(delete("/api/v1/reviews/" + id + "/helpful")).andExpect(jsonPath("$.helpfulCount").value(1));
        new Browser(mvc).perform(get(reviews()).param("sort", "helpful")).andExpect(jsonPath("$.items[0].helpfulCount").value(1));
    }

    @Test
    void reportsGoToModeratorsWhoHideWithAReasonTheAuthorSees() throws Exception {
        Browser author = customer();
        long id = write(author, FIVE);
        Browser reporter = customer();
        reporter.perform(post("/api/v1/reviews/" + id + "/report").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"SPAM\",\"note\":\"Advert link\"}")).andExpect(status().isNoContent());
        reporter.perform(post("/api/v1/reviews/" + id + "/report").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"SPAM\"}")).andExpect(status().isNoContent());
        author.perform(post("/api/v1/reviews/" + id + "/report").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"SPAM\"}")).andExpect(status().isConflict());
        assertThat(jdbc.sql("SELECT open_reports FROM product_review WHERE id = :id").param("id", id)
                .query(Integer.class).single()).isEqualTo(1);
        // Reported but not yet moderated: still visible.
        new Browser(mvc).perform(get(reviews())).andExpect(jsonPath("$.total").value(1));

        // Customers cannot moderate.
        reporter.perform(get("/api/v1/admin/reviews")).andExpect(status().isForbidden());
        reporter.perform(post("/api/v1/admin/reviews/" + id + "/hide").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"x\"}")).andExpect(status().isForbidden());

        assertThat(reviews.queue("reported", 1, 50).items()).anyMatch(r -> r.id() == id && r.reports().size() == 1);
        Browser moderator = new Browser(mvc);
        AuthTestSupport.signInStaff(moderator, jdbc, AuthTestSupport.newEmail(), "ADMIN");
        moderator.perform(get("/api/v1/admin/reviews").param("filter", "reported")).andExpect(status().isOk());
        moderator.perform(post("/api/v1/admin/reviews/" + id + "/hide").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"Contains an advertising link\"}")).andExpect(status().isNoContent());
        new Browser(mvc).perform(get(reviews())).andExpect(jsonPath("$.total").value(0));
        author.perform(get("/api/v1/account/reviews"))
                .andExpect(jsonPath("$[0].status").value("HIDDEN"))
                .andExpect(jsonPath("$[0].hiddenReason").value("Contains an advertising link"));
        assertThat(jdbc.sql("SELECT open_reports FROM product_review WHERE id = :id").param("id", id)
                .query(Integer.class).single()).isZero();

        moderator.perform(post("/api/v1/admin/reviews/" + id + "/restore")).andExpect(status().isNoContent());
        new Browser(mvc).perform(get(reviews())).andExpect(jsonPath("$.total").value(1));
        // Each decision is in the audit log, without the review text or the author.
        assertThat(jdbc.sql("SELECT action FROM audit_log WHERE entity_type = 'review' AND entity_id = :id ORDER BY id")
                .param("id", String.valueOf(id)).query(String.class).list()).containsExactly("review.hide", "review.restore");
        assertThat(jdbc.sql("SELECT after_data::text FROM audit_log WHERE action = 'review.hide' AND entity_id = :id")
                .param("id", String.valueOf(id)).query(String.class).single())
                .contains("Contains an advertising link").doesNotContain("author");
    }

    @Test
    void photosFollowTheImageRulesUpToFour() throws Exception {
        Browser author = customer();
        long id = write(author, FIVE);
        String url = "/api/v1/reviews/" + id + "/photos";
        author.perform(multipart(url).file(new MockMultipartFile("file", "fake.jpg", "image/jpeg",
                        "not an image at all".getBytes(StandardCharsets.UTF_8))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IMAGE_REJECTED"));
        for (int i = 0; i < 4; i++) {
            author.perform(multipart(url).file(new MockMultipartFile("file", "p.jpg", "image/jpeg",
                            TestImages.jpeg(1200, 1000, new Color(40 * i, 90, 120)))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.width").value(1200));
        }
        author.perform(multipart(url).file(new MockMultipartFile("file", "p.jpg", "image/jpeg",
                        TestImages.jpeg(1200, 1000, Color.PINK))))
                .andExpect(status().isConflict());
        customer().perform(multipart(url).file(new MockMultipartFile("file", "p.jpg", "image/jpeg",
                        TestImages.jpeg(1200, 1000, Color.RED))))
                .andExpect(status().isNotFound());
        new Browser(mvc).perform(get(reviews()).param("photos", "true"))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].photos.length()").value(4));
    }

    /** I27: deleting a hidden review and posting again doesn't put it back in the shop. */
    @Test
    void aHiddenReviewCannotBePutBackByPostingItAgain() throws Exception {
        Browser author = customer();
        long id = write(author, FIVE);
        Browser moderator = new Browser(mvc);
        AuthTestSupport.signInStaff(moderator, jdbc, AuthTestSupport.newEmail(), "ADMIN");
        moderator.perform(post("/api/v1/admin/reviews/" + id + "/hide").contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"Contains an advertising link\"}")).andExpect(status().isNoContent());

        author.perform(delete("/api/v1/reviews/" + id)).andExpect(status().isNoContent());
        long again = write(author, FIVE);
        new Browser(mvc).perform(get(reviews())).andExpect(jsonPath("$.total").value(0));
        author.perform(get("/api/v1/account/reviews")).andExpect(jsonPath("$[0].status").value("HIDDEN"))
                .andExpect(jsonPath("$[0].hiddenReason").value("Contains an advertising link"));

        // Staff can still decide the new text is fine; then the customer starts afresh.
        moderator.perform(post("/api/v1/admin/reviews/" + again + "/restore")).andExpect(status().isNoContent());
        new Browser(mvc).perform(get(reviews())).andExpect(jsonPath("$.total").value(1));
        author.perform(delete("/api/v1/reviews/" + again)).andExpect(status().isNoContent());
        write(author, ONE);
        new Browser(mvc).perform(get(reviews())).andExpect(jsonPath("$.total").value(1));
    }

    /** I34: a small file that opens into a huge picture is refused before it is opened. */
    @Test
    void aReviewPhotoThatOpensIntoAHugePictureIsRefused() throws Exception {
        Browser author = customer();
        long id = write(author, FIVE);
        author.perform(multipart("/api/v1/reviews/" + id + "/photos")
                        .file(new MockMultipartFile("file", "p.png", "image/png", TestImages.pngClaiming(6000, 5000))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("megapixels")));
    }

    @Test
    void deletingOneOfTwoCopiesOfAPhotoLeavesTheOtherWorking() throws Exception {
        Browser author = customer();
        long id = write(author, FIVE);
        String url = "/api/v1/reviews/" + id + "/photos";
        for (int i = 0; i < 2; i++) {
            author.perform(multipart(url).file(new MockMultipartFile("file", "p.jpg", "image/jpeg",
                    TestImages.jpeg(1200, 1000, Color.ORANGE)))).andExpect(status().isOk());
        }
        var rows = jdbc.sql("SELECT id, storage_key FROM review_image WHERE review_id = :id ORDER BY id").param("id", id).query().listOfRows();
        assertThat(rows).hasSize(2);
        author.perform(delete(url + "/" + rows.get(0).get("id"))).andExpect(status().is2xxSuccessful());
        mvc.perform(get("/media/" + rows.get(1).get("storage_key"))).andExpect(status().isOk());
        author.perform(delete(url + "/" + rows.get(1).get("id"))).andExpect(status().is2xxSuccessful());
        mvc.perform(get("/media/" + rows.get(1).get("storage_key"))).andExpect(status().isNotFound());
    }

    @Test
    void aVeryLargePageNumberIsJustEmpty() throws Exception {
        new Browser(mvc).perform(get(reviews()).param("page", "2147483647")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
        new Browser(mvc).perform(get("/api/v1/releases").param("page", "2147483647")).andExpect(status().isOk());
        new Browser(mvc).perform(get("/api/v1/products").param("page", "2147483647"))
                .andExpect(r -> assertThat(r.getResponse().getStatus()).isLessThan(500));
    }
}
