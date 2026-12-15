package com.blockandsole.pricing;

import static org.assertj.core.api.Assertions.assertThat;

import com.blockandsole.pricing.PriceCalculator.CouponRule;
import com.blockandsole.pricing.PriceCalculator.Delivery;
import com.blockandsole.pricing.PriceCalculator.Input;
import com.blockandsole.pricing.PriceCalculator.Line;
import com.blockandsole.pricing.PriceCalculator.Quote;
import com.blockandsole.pricing.PriceCalculator.ShippingRates;
import com.blockandsole.pricing.PriceCalculator.Target;
import com.blockandsole.pricing.PriceCalculator.Tax;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Unit tests of the calculation order, rounding and discount allocation (spec section 9). */
class PriceCalculatorTest {

    static final ShippingRates RATES = new ShippingRates(new BigDecimal("9.99"), new BigDecimal("99.00"),
            new BigDecimal("19.99"), new BigDecimal("0.00"));
    static final List<Tax> ON = List.of(new Tax("HST", new BigDecimal("0.13"), Set.of()));
    static final List<Tax> BC = List.of(new Tax("GST", new BigDecimal("0.05"), Set.of()),
            new Tax("PST", new BigDecimal("0.07"), Set.of("FOOTWEAR_CHILD")));

    static BigDecimal m(String v) {
        return new BigDecimal(v);
    }

    static Line line(long key, String price, int quantity) {
        return line(key, price, quantity, "FOOTWEAR_ADULT");
    }

    static Line line(long key, String price, int quantity, String taxCategory) {
        return new Line(key, key, 1, Set.of(10L), taxCategory, false, m(price), quantity);
    }

    static CouponRule percent(String value) {
        return coupon("PERCENT", value, null, null, "0", List.of());
    }

    static CouponRule coupon(String type, String value, Integer buy, Integer get, String minSpend, List<Target> targets) {
        return new CouponRule(1, "CODE", "Test", type, m(value), buy, get, m(minSpend), false, targets);
    }

    static Quote quote(List<Line> lines, CouponRule coupon, Delivery delivery, List<Tax> taxes) {
        return PriceCalculator.calculate(new Input(lines, coupon, delivery, RATES, taxes));
    }

    // --- the three required cases from spec section 9 -------------------------------------------

    @Test
    void ontarioGuestWithTenPercentCouponAndStandardDelivery() {
        Quote q = quote(List.of(line(1, "129.99", 1)), percent("10"), Delivery.STANDARD, ON);
        assertThat(q.discount()).isEqualByComparingTo("13.00");
        assertThat(q.merchandise()).isEqualByComparingTo("116.99");
        assertThat(q.shipping()).isEqualByComparingTo("0.00");
        assertThat(q.taxes()).singleElement().satisfies(t -> {
            assertThat(t.type()).isEqualTo("HST");
            assertThat(t.amount()).isEqualByComparingTo("15.21");
        });
        assertThat(q.total()).isEqualByComparingTo("132.20");
    }

    @Test
    void britishColumbiaGuestAdultShoeStandardDelivery() {
        Quote q = quote(List.of(line(1, "80.00", 1)), null, Delivery.STANDARD, BC);
        assertThat(q.shipping()).isEqualByComparingTo("9.99");
        assertThat(q.taxes().get(0).amount()).isEqualByComparingTo("4.50");
        assertThat(q.taxes().get(1).amount()).isEqualByComparingTo("6.30");
        assertThat(q.total()).isEqualByComparingTo("100.79");
    }

    @Test
    void britishColumbiaGuestChildrensShoePickupHasNoPst() {
        Quote q = quote(List.of(line(1, "60.00", 1, "FOOTWEAR_CHILD")), null, Delivery.PICKUP, BC);
        assertThat(q.shipping()).isEqualByComparingTo("0.00");
        assertThat(q.taxes().get(0).amount()).isEqualByComparingTo("3.00");
        assertThat(q.taxes().get(1).amount()).isEqualByComparingTo("0.00");
        assertThat(q.total()).isEqualByComparingTo("63.00");
    }

    // --- rules ---------------------------------------------------------------------------------

    @Test
    void discountIsSpreadByValueWithLeftoverCentsOnTheLastLine() {
        // $10 over three $33.33 lines: 3.33 + 3.33 + 3.34.
        Quote q = quote(List.of(line(1, "33.33", 1), line(2, "33.33", 1), line(3, "33.33", 1)),
                coupon("FIXED", "10", null, null, "0", List.of()), Delivery.STANDARD, List.of());
        assertThat(q.lines()).extracting(l -> l.discount().toPlainString()).containsExactly("3.33", "3.33", "3.34");
        assertThat(q.discount()).isEqualByComparingTo("10.00");
    }

    @Test
    void aFixedCouponNeverTakesTheTotalBelowZero() {
        Quote q = quote(List.of(line(1, "15.00", 1)), coupon("FIXED", "50", null, null, "0", List.of()),
                Delivery.PICKUP, ON);
        assertThat(q.discount()).isEqualByComparingTo("15.00");
        assertThat(q.total()).isEqualByComparingTo("0.00");
    }

    @Test
    void freeShippingIsJudgedAfterDiscounts() {
        // $105 - 10% = $94.50: under $99, so standard delivery is charged.
        Quote q = quote(List.of(line(1, "105.00", 1)), percent("10"), Delivery.STANDARD, List.of());
        assertThat(q.shipping()).isEqualByComparingTo("9.99");
        assertThat(q.freeShippingRemaining()).isEqualByComparingTo("4.50");
    }

    @Test
    void expressIsChargedEvenOverTheThreshold() {
        Quote q = quote(List.of(line(1, "150.00", 1)), null, Delivery.EXPRESS, List.of());
        assertThat(q.shipping()).isEqualByComparingTo("19.99");
    }

    @Test
    void aFreeShippingCodeRemovesStandardDelivery() {
        Quote q = quote(List.of(line(1, "40.00", 1)), coupon("FREE_SHIPPING", "0", null, null, "0", List.of()),
                Delivery.STANDARD, List.of());
        assertThat(q.shipping()).isEqualByComparingTo("0.00");
        assertThat(q.shippingDiscount()).isEqualByComparingTo("9.99");
        assertThat(q.couponProblem()).isNull();
    }

    @Test
    void buyOneGetOneDiscountsTheCheapestEligiblePairs() {
        // Units 120, 90, 90, 60: two pairs, the two cheapest (60 and 90) half price = 75.
        Quote q = quote(List.of(line(1, "120.00", 1), line(2, "90.00", 2), line(3, "60.00", 1)),
                coupon("BUY_X_GET_Y", "50", 1, 1, "0", List.of()), Delivery.STANDARD, List.of());
        assertThat(q.discount()).isEqualByComparingTo("75.00");
    }

    @Test
    void buyXGetYSaysHowManyMoreItemsAreNeeded() {
        Quote q = quote(List.of(line(1, "120.00", 1)), coupon("BUY_X_GET_Y", "100", 2, 1, "0", List.of()),
                Delivery.STANDARD, List.of());
        assertThat(q.discount()).isEqualByComparingTo("0.00");
        assertThat(q.couponProblem().code()).isEqualTo("NEEDS_MORE_ITEMS");
        assertThat(q.couponProblem().amount()).isEqualByComparingTo("2");
    }

    @Test
    void minimumSpendSaysHowMuchIsLeft() {
        Quote q = quote(List.of(line(1, "80.00", 1)), coupon("FIXED", "20", null, null, "100", List.of()),
                Delivery.STANDARD, List.of());
        assertThat(q.discount()).isEqualByComparingTo("0.00");
        assertThat(q.couponProblem().code()).isEqualTo("MIN_SPEND");
        assertThat(q.couponProblem().amount()).isEqualByComparingTo("20.00");
    }

    @Test
    void includedAndExcludedItemsDecideWhichLinesGetTheDiscount() {
        Line brandA = new Line(1, 1, 7, Set.of(), "FOOTWEAR_ADULT", false, m("100.00"), 1);
        Line brandB = new Line(2, 2, 8, Set.of(), "FOOTWEAR_ADULT", false, m("100.00"), 1);
        Quote onlyA = quote(List.of(brandA, brandB),
                coupon("PERCENT", "10", null, null, "0", List.of(new Target("BRAND", 7, false))), Delivery.STANDARD, List.of());
        assertThat(onlyA.lines()).extracting(l -> l.discount().toPlainString()).containsExactly("10.00", "0.00");

        Quote notProduct2 = quote(List.of(brandA, brandB),
                coupon("PERCENT", "10", null, null, "0", List.of(new Target("PRODUCT", 2, true))), Delivery.STANDARD, List.of());
        assertThat(notProduct2.lines()).extracting(l -> l.discount().toPlainString()).containsExactly("10.00", "0.00");

        Quote none = quote(List.of(brandB),
                coupon("PERCENT", "10", null, null, "0", List.of(new Target("BRAND", 7, false))), Delivery.STANDARD, List.of());
        assertThat(none.couponProblem().code()).isEqualTo("NOT_ELIGIBLE");
    }

    @Test
    void releasesAreExcludedUnlessTheCouponAllowsThem() {
        Line release = new Line(1, 1, 1, Set.of(), "FOOTWEAR_ADULT", true, m("200.00"), 1);
        assertThat(quote(List.of(release), percent("10"), Delivery.STANDARD, List.of()).couponProblem().code())
                .isEqualTo("NOT_ELIGIBLE");
        CouponRule allowing = new CouponRule(1, "C", "T", "PERCENT", m("10"), null, null, m("0"), true, List.of());
        assertThat(quote(List.of(release), allowing, Delivery.STANDARD, List.of()).discount()).isEqualByComparingTo("20.00");
    }

    @Test
    void shippingIsTaxedInTheSameShareAsTheGoods() {
        // BC, $50 child shoe + $30 adult shoe + $9.99 delivery: PST on 30 + 9.99 * 30/80 = 33.74625 -> 2.36.
        Quote q = quote(List.of(line(1, "50.00", 1, "FOOTWEAR_CHILD"), line(2, "30.00", 1)), null, Delivery.STANDARD, BC);
        assertThat(q.taxes().get(0).amount()).isEqualByComparingTo("4.50");
        assertThat(q.taxes().get(1).amount()).isEqualByComparingTo("2.36");
    }

    @Test
    void quebecRoundsEachTaxTypeOnce() {
        List<Tax> qc = List.of(new Tax("GST", m("0.05"), Set.of()), new Tax("QST", m("0.09975"), Set.of()));
        Quote q = quote(List.of(line(1, "19.99", 3)), null, Delivery.PICKUP, qc);
        assertThat(q.taxes().get(0).amount()).isEqualByComparingTo("3.00"); // 2.9985
        assertThat(q.taxes().get(1).amount()).isEqualByComparingTo("5.98"); // 5.982007...
        assertThat(q.total()).isEqualByComparingTo("68.95");
    }

    @Test
    void anEmptyBagCostsNothing() {
        Quote q = quote(List.of(), null, Delivery.STANDARD, ON);
        assertThat(q.total()).isEqualByComparingTo("0.00");
        assertThat(q.shipping()).isEqualByComparingTo("0.00");
    }
}
