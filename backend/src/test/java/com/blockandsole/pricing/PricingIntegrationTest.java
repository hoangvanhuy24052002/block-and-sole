package com.blockandsole.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.catalog.CatalogueFixtures;
import com.blockandsole.pricing.CouponService.CouponCustomer;
import com.blockandsole.pricing.PriceCalculator.Delivery;
import com.blockandsole.pricing.PriceCalculator.Line;
import com.blockandsole.pricing.PriceCalculator.Quote;
import com.blockandsole.shared.error.ApiException;
import java.awt.Color;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
@Import(CatalogueFixtures.class)
class PricingIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired CatalogueFixtures fx;
    @Autowired PricingService pricing;
    @Autowired CouponService coupons;
    @Autowired TransactionTemplate tx;
    @Autowired tools.jackson.databind.ObjectMapper json;

    long brand;
    long category;

    @BeforeEach
    void setUp() {
        String brandSlug = CatalogueFixtures.unique("brand");
        brand = fx.brand(brandSlug, "Brand " + brandSlug);
        fx.category("men", "Men");
        category = fx.category("men/" + CatalogueFixtures.unique("cat"), "Pricing test");
    }

    /** A published shoe at {@code price} with 5 pairs in size 11; returns that size's SKU. */
    private String shoe(String price, String taxCategory) {
        long product = fx.product(CatalogueFixtures.unique("price"), "Price Runner", brand, "MEN", category, "x");
        jdbc.sql("UPDATE product SET tax_category = :t WHERE id = :id").param("t", taxCategory).param("id", product).update();
        long colour = fx.colourway(product, "Cloud", "white", price, null, 0);
        fx.sizes(colour, 0, 0, 5);
        fx.primaryImage(colour, Color.WHITE);
        fx.publish(product);
        return jdbc.sql("SELECT sku FROM product_variant WHERE colourway_id = :c ORDER BY size_sort DESC LIMIT 1")
                .param("c", colour).query(String.class).single();
    }

    private String coupon(String sql) {
        String code = CatalogueFixtures.unique("C").toUpperCase().replaceAll("[^A-Z0-9]", "");
        jdbc.sql("INSERT INTO coupon (code, description, type, value, buy_quantity, get_quantity, min_spend, "
                        + "total_limit, per_customer_limit, members_only) VALUES (:code, 'Test', " + sql + ")")
                .param("code", code).update();
        return code;
    }

    private long couponId(String code) {
        return coupons.idForCode(code).orElseThrow();
    }

    private ResultActions add(Browser b, String sku, int quantity) throws Exception {
        return b.perform(post("/api/v1/cart/items").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"%s\",\"quantity\":%d}".formatted(sku, quantity)));
    }

    private ResultActions apply(Browser b, String code) throws Exception {
        return b.perform(put("/api/v1/cart/coupon").contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"%s\"}".formatted(code)));
    }

    // --- the three required cases, end to end through the bag ----------------------------------

    @Test
    void ontarioGuestTenPercentCouponStandardDelivery() throws Exception {
        Browser guest = new Browser(mvc);
        add(guest, shoe("129.99", "FOOTWEAR_ADULT"), 1).andExpect(status().isOk());
        String code = coupon("'PERCENT', 10, NULL, NULL, 0, NULL, NULL, FALSE");
        apply(guest, code.toLowerCase()).andExpect(status().isOk())
                .andExpect(jsonPath("$.coupon.code").value(code))
                .andExpect(jsonPath("$.discount").value(13.00))
                .andExpect(jsonPath("$.shipping").value(0.00));
        guest.perform(get("/api/v1/cart/estimate").param("province", "ON")).andExpect(status().isOk())
                .andExpect(jsonPath("$.discount").value(13.00))
                .andExpect(jsonPath("$.shipping").value(0.00))
                .andExpect(jsonPath("$.taxes[0].type").value("HST"))
                .andExpect(jsonPath("$.taxes[0].amount").value(15.21))
                .andExpect(jsonPath("$.total").value(132.20));
    }

    @Test
    void britishColumbiaGuestAdultShoeStandardDelivery() throws Exception {
        Browser guest = new Browser(mvc);
        add(guest, shoe("80.00", "FOOTWEAR_ADULT"), 1).andExpect(status().isOk());
        guest.perform(get("/api/v1/cart/estimate").param("province", "BC")).andExpect(status().isOk())
                .andExpect(jsonPath("$.shipping").value(9.99))
                .andExpect(jsonPath("$.taxes[0].type").value("GST"))
                .andExpect(jsonPath("$.taxes[0].amount").value(4.50))
                .andExpect(jsonPath("$.taxes[1].type").value("PST"))
                .andExpect(jsonPath("$.taxes[1].amount").value(6.30))
                .andExpect(jsonPath("$.total").value(100.79));
    }

    @Test
    void britishColumbiaGuestChildrensShoePickedUpInAVancouverStore() {
        long store = jdbc.sql("""
                        INSERT INTO location (code, name, type, city, province) VALUES (:code, 'Test store', 'STORE', 'Vancouver', 'BC')
                        RETURNING id
                        """).param("code", CatalogueFixtures.unique("ST")).query(Long.class).single();
        String province = pricing.storeProvince(store);
        Quote q = pricing.quote(List.of(new Line(1, 1, brand, Set.of(), "FOOTWEAR_CHILD", false, new BigDecimal("60.00"), 1)),
                null, Delivery.PICKUP, province, com.blockandsole.rewards.RewardsService.Member.GUEST, 0);
        assertThat(q.taxes()).extracting(PriceCalculator.TaxLine::type).containsExactly("GST", "PST");
        assertThat(q.taxes().get(0).amount()).isEqualByComparingTo("3.00");
        assertThat(q.taxes().get(1).amount()).isEqualByComparingTo("0.00");
        assertThat(q.total()).isEqualByComparingTo("63.00");
    }

    @Test
    void theTaxTableHasEveryProvinceAtTheSpecRates() {
        assertThat(pricing.taxes("ON")).singleElement().satisfies(t -> assertThat(t.rate()).isEqualByComparingTo("0.13"));
        assertThat(pricing.taxes("NS")).singleElement().satisfies(t -> assertThat(t.rate()).isEqualByComparingTo("0.14"));
        assertThat(pricing.taxes("QC")).extracting(PriceCalculator.Tax::rate)
                .usingElementComparator(BigDecimal::compareTo).containsExactly(new BigDecimal("0.05"), new BigDecimal("0.09975"));
        assertThat(pricing.taxes("SK").get(1).rate()).isEqualByComparingTo("0.06");
        for (String p : PricingService.PROVINCES) {
            assertThat(pricing.taxes(p)).as(p).isNotEmpty();
        }
        assertThat(pricing.taxes("BC").get(1).exemptCategories()).containsExactly("FOOTWEAR_CHILD");
    }

    // --- coupons in the bag ------------------------------------------------------------------------

    @Test
    void unknownAndUnusableCodesAreRefusedWithTheReason() throws Exception {
        Browser guest = new Browser(mvc);
        add(guest, shoe("80.00", "FOOTWEAR_ADULT"), 1).andExpect(status().isOk());
        apply(guest, "NOPE-NOPE").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("COUPON_REJECTED"));
        String members = coupon("'PERCENT', 15, NULL, NULL, 0, NULL, NULL, TRUE");
        apply(guest, members).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value("Sign in to use this code."));
        String minSpend = coupon("'FIXED', 20, NULL, NULL, 100, NULL, NULL, FALSE");
        apply(guest, minSpend).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value("Spend $20.00 more to use this code."));
        String expired = coupon("'PERCENT', 10, NULL, NULL, 0, NULL, NULL, FALSE");
        jdbc.sql("UPDATE coupon SET starts_at = now() - INTERVAL '2 days', ends_at = now() - INTERVAL '1 day' WHERE code = :c")
                .param("c", expired).update();
        apply(guest, expired).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value("This code has expired."));
        guest.perform(get("/api/v1/cart")).andExpect(jsonPath("$.coupon").doesNotExist());
    }

    @Test
    void aCodeStaysOnTheBagAndExplainsWhenTheBagNoLongerQualifies() throws Exception {
        Browser guest = new Browser(mvc);
        add(guest, shoe("60.00", "FOOTWEAR_ADULT"), 2).andExpect(status().isOk());
        String code = coupon("'FIXED', 20, NULL, NULL, 100, NULL, NULL, FALSE");
        apply(guest, code).andExpect(status().isOk()).andExpect(jsonPath("$.discount").value(20.00))
                .andExpect(jsonPath("$.estimatedTotal").value(100.00)); // 120 - 20, delivery free at $99
        long itemId = jdbc.sql("""
                        SELECT ci.id FROM cart_item ci JOIN cart c ON c.id = ci.cart_id
                        JOIN coupon k ON k.id = c.coupon_id WHERE k.code = :c
                        """).param("c", code).query(Long.class).single();
        guest.perform(patch("/api/v1/cart/items/" + itemId).contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coupon.code").value(code))
                .andExpect(jsonPath("$.coupon.problem").value("MIN_SPEND"))
                .andExpect(jsonPath("$.coupon.amount").value(40.00))
                .andExpect(jsonPath("$.discount").value(0.00));
        guest.perform(delete("/api/v1/cart/coupon")).andExpect(status().isOk())
                .andExpect(jsonPath("$.coupon").doesNotExist());
    }

    @Test
    void theEstimateRefusesUnknownProvinces() throws Exception {
        new Browser(mvc).perform(get("/api/v1/cart/estimate").param("province", "XX"))
                .andExpect(status().isBadRequest());
    }

    // --- usage limits under simultaneous checkouts -------------------------------------------------

    private int race(int buyers, java.util.function.IntFunction<Runnable> buyer) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(buyers);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger won = new AtomicInteger();
        List<Future<?>> results = new ArrayList<>();
        for (int i = 0; i < buyers; i++) {
            Runnable r = buyer.apply(i);
            results.add(pool.submit(() -> {
                start.await();
                try {
                    r.run();
                    won.incrementAndGet();
                } catch (ApiException e) {
                    assertThat(e.code().name()).isEqualTo("COUPON_REJECTED");
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> f : results) {
            f.get();
        }
        pool.shutdown();
        return won.get();
    }

    @Test
    void theLastUseOfACouponGoesToExactlyOneOfEightSimultaneousCheckouts() throws Exception {
        long id = couponId(coupon("'PERCENT', 10, NULL, NULL, 0, 1, NULL, FALSE"));
        String run = CatalogueFixtures.unique("race");
        int won = race(8, i -> () -> tx.executeWithoutResult(s ->
                coupons.claim(id, new CouponCustomer(null, "buyer" + i + "@example.com"), run + "-" + i)));
        assertThat(won).isEqualTo(1);
        assertThat(jdbc.sql("SELECT times_used FROM coupon WHERE id = :id").param("id", id).query(Integer.class).single())
                .isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM coupon_redemption WHERE coupon_id = :id").param("id", id)
                .query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void oneCustomerCannotUseAOncePerCustomerCodeTwiceAtTheSameTime() throws Exception {
        long id = couponId(coupon("'PERCENT', 10, NULL, NULL, 0, NULL, 1, FALSE"));
        String run = CatalogueFixtures.unique("same");
        int won = race(6, i -> () -> tx.executeWithoutResult(s ->
                coupons.claim(id, new CouponCustomer(null, " Same@Example.com "), run + "-" + i)));
        assertThat(won).isEqualTo(1);
    }

    @Test
    void aReleasedUseIsGivenBackAndReleasingTwiceChangesNothing() {
        long id = couponId(coupon("'PERCENT', 10, NULL, NULL, 0, 1, NULL, FALSE"));
        String ref = CatalogueFixtures.unique("ref");
        tx.executeWithoutResult(s -> coupons.claim(id, new CouponCustomer(null, "a@example.com"), ref));
        assertThatThrownBy(() -> tx.executeWithoutResult(s ->
                coupons.claim(id, new CouponCustomer(null, "b@example.com"), ref + "b")))
                .isInstanceOf(ApiException.class).hasMessage("This code has been fully used.");
        coupons.release(ref);
        coupons.release(ref);
        assertThat(jdbc.sql("SELECT times_used FROM coupon WHERE id = :id").param("id", id).query(Integer.class).single())
                .isZero();
        tx.executeWithoutResult(s -> coupons.claim(id, new CouponCustomer(null, "b@example.com"), ref + "b"));
        coupons.redeem(ref + "b");
        coupons.release(ref + "b"); // a paid use is never given back
        assertThat(jdbc.sql("SELECT times_used FROM coupon WHERE id = :id").param("id", id).query(Integer.class).single())
                .isEqualTo(1);
    }

    // --- first order only (review finding I18) ---------------------------------------------------

    private String firstOrderCode() {
        String code = coupon("'PERCENT', 10, NULL, NULL, 0, NULL, NULL, FALSE");
        jdbc.sql("UPDATE coupon SET first_order_only = TRUE WHERE code = :c").param("c", code).update();
        return code;
    }

    @Test
    void aFirstOrderCodeIsForPeopleWhoNeverPaidForAnOrder() throws Exception {
        String sku = shoe("80.00", "FOOTWEAR_ADULT");
        String code = firstOrderCode();
        Browser customer = new Browser(mvc);
        String email = com.blockandsole.auth.AuthTestSupport.newEmail();
        com.blockandsole.auth.AuthTestSupport.signUpVerified(customer, jdbc, email);
        add(customer, sku, 1).andExpect(status().isOk());
        apply(customer, code).andExpect(status().isOk()).andExpect(jsonPath("$.discount").value(8.00));
        customer.perform(delete("/api/v1/cart/coupon")).andExpect(status().isOk());

        String number = com.blockandsole.order.OrderTestSupport.buy(mvc, customer, json, sku, email);
        add(customer, sku, 1).andExpect(status().isOk());
        apply(customer, code).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail").value("This code is for your first order."));

        // An order cancelled before it shipped was never really their first.
        jdbc.sql("UPDATE customer_order SET status = 'CANCELLED' WHERE order_number = :n").param("n", number).update();
        apply(customer, code).andExpect(status().isOk());
    }

    @Test
    void anEarlierGuestOrderWithTheSameEmailCountsToo() throws Exception {
        String sku = shoe("80.00", "FOOTWEAR_ADULT");
        String code = firstOrderCode();
        String email = com.blockandsole.auth.AuthTestSupport.newEmail();
        com.blockandsole.order.OrderTestSupport.buy(mvc, new Browser(mvc), json, sku, email.toUpperCase());

        Browser customer = new Browser(mvc);
        long userId = com.blockandsole.auth.AuthTestSupport.signUpVerified(customer, jdbc, email);
        add(customer, sku, 1).andExpect(status().isOk());
        apply(customer, code).andExpect(status().isUnprocessableContent());
        // Typing another email at checkout does not get around it, and nor does a new account.
        String other = com.blockandsole.auth.AuthTestSupport.newEmail();
        assertThatThrownBy(() -> tx.executeWithoutResult(s ->
                coupons.claim(couponId(code), new CouponCustomer(userId, other), CatalogueFixtures.unique("first"))))
                .isInstanceOf(ApiException.class).hasMessage("This code is for your first order.");
        long stranger = com.blockandsole.auth.AuthTestSupport.signUpVerified(new Browser(mvc), jdbc, other);
        assertThatThrownBy(() -> tx.executeWithoutResult(s ->
                coupons.claim(couponId(code), new CouponCustomer(stranger, email), CatalogueFixtures.unique("first"))))
                .isInstanceOf(ApiException.class).hasMessage("This code is for your first order.");
    }

    @Test
    void aFirstOrderCodeWorksOncePerCustomerEvenWithoutALimitOfItsOwn() throws Exception {
        long id = couponId(firstOrderCode());
        String email = com.blockandsole.auth.AuthTestSupport.newEmail();
        long userId = com.blockandsole.auth.AuthTestSupport.signUpVerified(new Browser(mvc), jdbc, email);
        String run = CatalogueFixtures.unique("once");
        int won = race(4, i -> () -> tx.executeWithoutResult(s -> coupons.claim(id, new CouponCustomer(userId, email), run + "-" + i)));
        assertThat(won).isEqualTo(1);
    }

    @Test
    void aLatePaymentCannotTakeAFirstOrderCodeBackAfterAnotherPaidOrder() throws Exception {
        long id = couponId(firstOrderCode());
        Browser customer = new Browser(mvc);
        String email = com.blockandsole.auth.AuthTestSupport.newEmail();
        long userId = com.blockandsole.auth.AuthTestSupport.signUpVerified(customer, jdbc, email);
        String ref = CatalogueFixtures.unique("late");
        tx.executeWithoutResult(s -> coupons.claim(id, new CouponCustomer(userId, email), ref));
        coupons.release(ref);
        tx.executeWithoutResult(s -> coupons.claimAgain(ref)); // nothing bought meanwhile: it counts again
        coupons.release(ref);
        com.blockandsole.order.OrderTestSupport.buy(mvc, customer, json, shoe("80.00", "FOOTWEAR_ADULT"), email);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> coupons.claimAgain(ref)))
                .isInstanceOf(ApiException.class).hasMessage("This code is for your first order.");
    }

    @Test
    void aNewTaxRateReplacesTheOldOneEvenWhenNobodyEndedIt() {
        tx.executeWithoutResult(s -> {
            jdbc.sql("INSERT INTO tax_rate (province, tax_type, rate, effective_from) VALUES ('NU', 'GST', 0.06, '2026-01-01')").update();
            assertThat(pricing.taxes("NU")).singleElement().satisfies(t -> assertThat(t.rate()).isEqualByComparingTo("0.06"));
            s.setRollbackOnly();
        });
    }
}
