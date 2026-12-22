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

    // --- automatic promotions (Phase 10a, D66) ----------------------------------------------------

    static CouponRule promotion(long id, String name, String type, String value, String minSpend, List<Target> targets) {
        return new CouponRule(id, null, name, type, m(value), null, null, m(minSpend), false, targets);
    }

    static CouponRule stackable(CouponRule c) {
        return new CouponRule(c.id(), c.code(), c.description(), c.type(), c.value(), c.buyQuantity(), c.getQuantity(),
                c.minSpend(), c.includeReleases(), c.targets(), true);
    }

    static Quote quote(List<Line> lines, CouponRule coupon, List<CouponRule> promotions) {
        return PriceCalculator.calculate(new Input(lines, coupon, Delivery.STANDARD, RATES, ON, promotions));
    }

    @Test
    void aPromotionAppliesWithoutACodeAndIsSpreadOverItsLines() {
        Quote q = quote(List.of(line(1, "60.00", 1), line(2, "40.00", 1)), null,
                List.of(promotion(7, "Spring 20", "PERCENT", "20", "0", List.of())));
        assertThat(q.promotion()).isNotNull();
        assertThat(q.promotion().name()).isEqualTo("Spring 20");
        assertThat(q.promotion().discount()).isEqualByComparingTo("20.00");
        assertThat(q.discount()).isEqualByComparingTo("20.00");
        assertThat(q.couponDiscount()).isEqualByComparingTo("0.00");
        assertThat(q.lines().get(0).discount()).isEqualByComparingTo("12.00");
        assertThat(q.lines().get(1).discount()).isEqualByComparingTo("8.00");
    }

    @Test
    void theBestOfSeveralPromotionsApplies() {
        Quote q = quote(List.of(line(1, "100.00", 1)), null, List.of(
                promotion(1, "Ten off", "FIXED", "10", "0", List.of()),
                promotion(2, "Fifteen percent", "PERCENT", "15", "0", List.of()),
                promotion(3, "Big spenders", "PERCENT", "50", "500", List.of())));
        assertThat(q.promotion().id()).isEqualTo(2);
        assertThat(q.discount()).isEqualByComparingTo("15.00");
    }

    @Test
    void aPromotionLimitedToABrandLeavesOtherItemsAlone() {
        // $110 stays above the free-delivery threshold after $5 off, so the promotion is a real saving.
        Line other = new Line(2, 2, 99, Set.of(10L), "FOOTWEAR_ADULT", false, m("60.00"), 1);
        Quote q = quote(List.of(line(1, "50.00", 1), other), null,
                List.of(promotion(1, "Brand week", "PERCENT", "10", "0", List.of(new Target("BRAND", 1, false)))));
        assertThat(q.lines().get(0).discount()).isEqualByComparingTo("5.00");
        assertThat(q.lines().get(1).discount()).isEqualByComparingTo("0.00");
    }

    @Test
    void aStackableCouponWorksOnWhatThePromotionLeft() {
        Quote q = quote(List.of(line(1, "100.00", 1)), stackable(percent("10")),
                List.of(promotion(1, "Twenty", "PERCENT", "20", "0", List.of())));
        // 20% of 100 = 20, then 10% of the 80 left = 8.
        assertThat(q.promotion().discount()).isEqualByComparingTo("20.00");
        assertThat(q.couponDiscount()).isEqualByComparingTo("8.00");
        assertThat(q.discount()).isEqualByComparingTo("28.00");
        assertThat(q.couponProblem()).isNull();
    }

    @Test
    void aCodeThatCannotBeCombinedGivesTheCustomerTheBetterOfTheTwo() {
        List<CouponRule> twenty = List.of(promotion(1, "Twenty", "PERCENT", "20", "0", List.of()));
        // The promotion saves more: the code gives nothing and says why.
        Quote promoWins = quote(List.of(line(1, "100.00", 1)), percent("10"), twenty);
        assertThat(promoWins.promotion()).isNotNull();
        assertThat(promoWins.discount()).isEqualByComparingTo("20.00");
        assertThat(promoWins.couponProblem().code()).isEqualTo("BETTER_OFFER");
        // The code saves more: the promotion is left out.
        Quote codeWins = quote(List.of(line(1, "100.00", 1)), percent("30"), twenty);
        assertThat(codeWins.promotion()).isNull();
        assertThat(codeWins.discount()).isEqualByComparingTo("30.00");
        assertThat(codeWins.couponProblem()).isNull();
        // A tie goes to the code the customer entered.
        Quote tie = quote(List.of(line(1, "100.00", 1)), percent("20"), twenty);
        assertThat(tie.promotion()).isNull();
        assertThat(tie.couponDiscount()).isEqualByComparingTo("20.00");
    }

    @Test
    void aFreeDeliveryPromotionCountsWhatItSavesOnDelivery() {
        Quote q = quote(List.of(line(1, "50.00", 1)), null,
                List.of(promotion(1, "Free delivery weekend", "FREE_SHIPPING", "0", "0", List.of())));
        assertThat(q.promotion().name()).isEqualTo("Free delivery weekend");
        assertThat(q.promotion().discount()).isEqualByComparingTo("0.00");
        assertThat(q.shipping()).isEqualByComparingTo("0.00");
        assertThat(q.shippingDiscount()).isEqualByComparingTo("9.99");
        // Above the free-delivery threshold it saves nothing, so it does not apply.
        Quote over = quote(List.of(line(1, "120.00", 1)), null,
                List.of(promotion(1, "Free delivery weekend", "FREE_SHIPPING", "0", "0", List.of())));
        assertThat(over.promotion()).isNull();
    }

    @Test
    void aCouponsMinimumSpendIsJudgedBeforeThePromotion() {
        CouponRule fiftyMinimum = stackable(coupon("FIXED", "5", null, null, "100", List.of()));
        Quote q = quote(List.of(line(1, "100.00", 1)), fiftyMinimum,
                List.of(promotion(1, "Twenty", "PERCENT", "20", "0", List.of())));
        assertThat(q.couponProblem()).isNull();
        assertThat(q.discount()).isEqualByComparingTo("25.00");
    }

    // --- rewards and level perks (Phase 12) -----------------------------------------------------

    static Quote rewardQuote(List<Line> lines, CouponRule coupon, int available, int requested, Delivery delivery,
                             PriceCalculator.ShippingPerk perk) {
        return PriceCalculator.calculate(new Input(lines, coupon, delivery, RATES, ON, List.of(),
                new PriceCalculator.Reward(1000, m("5.00"), 50, available, requested), perk));
    }

    @Test
    void pointsComeOffBeforeTaxInWholeStepsSpreadOverTheLines() {
        Quote q = rewardQuote(List.of(line(1, "60.00", 1), line(2, "40.00", 1)), null, 5000, 2500, Delivery.STANDARD,
                PriceCalculator.ShippingPerk.NONE);
        assertThat(q.reward().points()).as("rounded down to whole steps").isEqualTo(2000);
        assertThat(q.reward().discount()).isEqualByComparingTo("10.00");
        assertThat(q.lines().get(0).discount()).isEqualByComparingTo("6.00");
        assertThat(q.lines().get(1).discount()).isEqualByComparingTo("4.00");
        assertThat(q.merchandise()).isEqualByComparingTo("90.00");
        // Free delivery is judged before points: 00 of goods still ships free.
        assertThat(q.shipping()).isEqualByComparingTo("0.00");
        assertThat(q.tax()).isEqualByComparingTo("11.70");
        assertThat(q.total()).isEqualByComparingTo("101.70");
    }

    @Test
    void pointsPayAtMostHalfOfWhatIsLeftAfterTheCoupon() {
        Quote q = rewardQuote(List.of(line(1, "100.00", 1)), percent("10"), 50_000, 50_000, Delivery.STANDARD,
                PriceCalculator.ShippingPerk.NONE);
        // 0 after the coupon; half is 5: nine  steps.
        assertThat(q.reward().maxPoints()).isEqualTo(9000);
        assertThat(q.reward().points()).isEqualTo(9000);
        assertThat(q.discount()).isEqualByComparingTo("55.00");
        Quote poor = rewardQuote(List.of(line(1, "100.00", 1)), null, 1999, 5000, Delivery.STANDARD,
                PriceCalculator.ShippingPerk.NONE);
        assertThat(poor.reward().maxPoints()).as("the balance limits it too").isEqualTo(1000);
        assertThat(poor.reward().points()).isEqualTo(1000);
    }

    @Test
    void levelPerksMakeStandardAndForEliteExpressDeliveryFree() {
        Quote street = rewardQuote(List.of(line(1, "50.00", 1)), null, 0, 0, Delivery.STANDARD, PriceCalculator.ShippingPerk.STANDARD);
        assertThat(street.shipping()).isEqualByComparingTo("0.00");
        assertThat(street.shippingDiscount()).isEqualByComparingTo("9.99");
        assertThat(street.shippingPerk()).isTrue();
        assertThat(street.freeShippingRemaining()).isEqualByComparingTo("0.00");
        Quote streetExpress = rewardQuote(List.of(line(1, "50.00", 1)), null, 0, 0, Delivery.EXPRESS, PriceCalculator.ShippingPerk.STANDARD);
        assertThat(streetExpress.shipping()).isEqualByComparingTo("19.99");
        Quote elite = rewardQuote(List.of(line(1, "50.00", 1)), null, 0, 0, Delivery.EXPRESS,
                PriceCalculator.ShippingPerk.STANDARD_AND_EXPRESS);
        assertThat(elite.shipping()).isEqualByComparingTo("0.00");
        assertThat(elite.shippingPerk()).isTrue();
        assertThat(elite.total()).isEqualByComparingTo("56.50");
    }

    // --- review findings I17 and I19 ------------------------------------------------------------

    @Test
    void aPromotionNeverMakesTheTotalHigherDeliveryIncluded() {
        for (List<Tax> taxes : List.of(ON, BC, List.<Tax>of())) {
            for (int dollars = 95; dollars <= 115; dollars++) {
                List<Line> bag = List.of(line(1, dollars + ".00", 1));
                BigDecimal without = quote(bag, null, Delivery.STANDARD, taxes).total();
                for (String type : List.of("PERCENT", "FIXED")) {
                    for (int value = 1; value <= 15; value++) {
                        Quote with = PriceCalculator.calculate(new Input(bag, null, Delivery.STANDARD, RATES, taxes,
                                List.of(promotion(1, "Sale", type, value + "", "0", List.of()))));
                        assertThat(with.total()).as("$%d, %s %d", dollars, type, value).isLessThanOrEqualTo(without);
                    }
                }
            }
        }
    }

    @Test
    void theChosenPromotionIsTheOneThatCostsLeastWithDelivery() {
        List<CouponRule> both = List.of(promotion(1, "Five", "PERCENT", "5", "0", List.of()),
                promotion(2, "Fifteen", "PERCENT", "15", "0", List.of()));
        // $100: 5% off would cost 95 + 9.99; 15% off costs 85 + 9.99, less than 100 with free delivery.
        Quote q = quote(List.of(line(1, "100.00", 1)), null, both);
        assertThat(q.promotion().id()).isEqualTo(2);
        // Pickup is free anyway, so 5% off is a real saving there.
        Quote pickup = PriceCalculator.calculate(new Input(List.of(line(1, "100.00", 1)), null, Delivery.PICKUP, RATES,
                List.of(), both.subList(0, 1)));
        assertThat(pickup.promotion().id()).isEqualTo(1);
        assertThat(pickup.total()).isEqualByComparingTo("95.00");
    }

    @Test
    void leftoverCentsNeverGoToAFreeItem() {
        List<CouponRule> freeSocks = List.of(promotion(1, "Free socks", "PERCENT", "100", "0", List.of(new Target("PRODUCT", 3, false))));
        List<Line> bag = List.of(line(1, "33.33", 1), line(2, "66.68", 1), line(3, "12.00", 1));
        Quote points = PriceCalculator.calculate(new Input(bag, null, Delivery.STANDARD, RATES, ON, freeSocks,
                new PriceCalculator.Reward(1000, m("5.00"), 50, 5000, 1000), PriceCalculator.ShippingPerk.NONE));
        Quote code = quote(bag, stackable(coupon("FIXED", "10", null, null, "0", List.of())), freeSocks);
        assertThat(points.discount()).isEqualByComparingTo("17.00");
        assertThat(code.discount()).isEqualByComparingTo("22.00");
        for (Quote q : List.of(points, code)) {
            assertThat(q.lines().get(2).net()).isEqualByComparingTo("0.00");
            assertThat(q.lines()).allSatisfy(l -> assertThat(l.net()).isGreaterThanOrEqualTo(BigDecimal.ZERO));
            assertThat(q.lines().stream().map(PriceCalculator.PricedLine::discount).reduce(BigDecimal.ZERO, BigDecimal::add))
                    .isEqualByComparingTo(q.discount());
        }
    }

    @Test
    void leftoverCentsNeverTakeALinePastItsPrice() {
        // Everything but one cent off: rounding leaves more cents than the one-cent last line can take.
        Quote q = quote(List.of(line(1, "3.33", 1), line(2, "3.33", 1), line(3, "3.33", 1), line(4, "0.01", 1)),
                coupon("FIXED", "9.98", null, null, "0", List.of()), Delivery.PICKUP, List.of());
        assertThat(q.discount()).isEqualByComparingTo("9.98");
        assertThat(q.lines()).allSatisfy(l -> assertThat(l.net()).isGreaterThanOrEqualTo(BigDecimal.ZERO));
    }
}
