package com.blockandsole.order;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** What was paid per item, with its tax share (spec section 15), against the spec's checkout examples. */
class RefundMathTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    @Test
    void anOntarioShoeWithACouponPaysBackExactlyWhatWasCharged() {
        // $129.99 shoe, 10% coupon: merchandise $116.99, free delivery, HST $15.21, total $132.20.
        RefundMath.Order o = new RefundMath.Order(List.of(new RefundMath.Line(1, 1, d("116.99"), "FOOTWEAR_ADULT")),
                d("0.00"), List.of(new RefundMath.Tax("HST", d("15.21"), Set.of())));
        assertThat(RefundMath.items(o, Map.of(1L, 1))).containsEntry(1L, d("132.20"));
        assertThat(RefundMath.delivery(o)).isEqualByComparingTo("0.00");
    }

    @Test
    void deliveryAndItsTaxAreSharedOutLikeTheCheckoutChargedThem() {
        // BC $80.00 adult shoe, standard $9.99: GST $4.50, PST $6.30, total $100.79.
        RefundMath.Order o = new RefundMath.Order(List.of(new RefundMath.Line(1, 1, d("80.00"), "FOOTWEAR_ADULT")),
                d("9.99"), List.of(new RefundMath.Tax("GST", d("4.50"), Set.of()), new RefundMath.Tax("PST", d("6.30"), Set.of())));
        BigDecimal item = RefundMath.items(o, Map.of(1L, 1)).get(1L);
        BigDecimal delivery = RefundMath.delivery(o);
        assertThat(item.add(delivery)).isEqualByComparingTo("100.79");
        assertThat(item).isEqualByComparingTo("89.60");
    }

    @Test
    void aTaxExemptChildrensShoeGetsNoShareOfThatTax() {
        // BC: an adult shoe $80 and a children's shoe $60 (PST exempt), pickup. GST 5% on both, PST 7% on the adult one.
        RefundMath.Order o = new RefundMath.Order(List.of(new RefundMath.Line(1, 1, d("80.00"), "FOOTWEAR_ADULT"),
                new RefundMath.Line(2, 1, d("60.00"), "FOOTWEAR_CHILD")), d("0.00"),
                List.of(new RefundMath.Tax("GST", d("7.00"), Set.of()), new RefundMath.Tax("PST", d("5.60"), Set.of("FOOTWEAR_CHILD"))));
        Map<Long, BigDecimal> paid = RefundMath.items(o, Map.of(1L, 1, 2L, 1));
        assertThat(paid.get(1L)).isEqualByComparingTo("89.60");
        assertThat(paid.get(2L)).isEqualByComparingTo("63.00");
    }

    @Test
    void unitsOfALineShareItEvenly() {
        RefundMath.Order o = new RefundMath.Order(List.of(new RefundMath.Line(1, 2, d("200.00"), "FOOTWEAR_ADULT")),
                d("0.00"), List.of(new RefundMath.Tax("HST", d("26.00"), Set.of())));
        assertThat(RefundMath.items(o, Map.of(1L, 1)).get(1L)).isEqualByComparingTo("113.00");
        assertThat(RefundMath.items(o, Map.of(1L, 5)).get(1L)).isEqualByComparingTo("226.00");
    }

    private static RefundMath.Past past(int units, String amount, boolean gone) {
        return new RefundMath.Past(1, units, d(amount), gone);
    }

    @Test
    void earlierRefundsComeOffTheUnitsTheyWereFor() {
        // Three pairs at $113.00 each.
        RefundMath.Order o = new RefundMath.Order(List.of(new RefundMath.Line(1, 3, d("300.00"), "FOOTWEAR_ADULT")),
                d("0.00"), List.of(new RefundMath.Tax("HST", d("39.00"), Set.of())));
        assertThat(RefundMath.left(o, 1, 2, 0, List.of())).isEqualByComparingTo("226.00");
        assertThat(RefundMath.left(o, 1, 1, 0, List.of(past(1, "113.00", false)))).isEqualByComparingTo("0.00");
        assertThat(RefundMath.left(o, 1, 1, 0, List.of(past(3, "30.00", false)))).isEqualByComparingTo("103.00");
        // One pair cancelled and paid back, then $20 off one of those left: the next to go gives $93, the last $113.
        List<RefundMath.Past> two = List.of(past(1, "113.00", true), past(1, "20.00", false));
        assertThat(RefundMath.left(o, 1, 1, 1, two)).isEqualByComparingTo("93.00");
        assertThat(RefundMath.left(o, 1, 2, 1, two)).isEqualByComparingTo("206.00");
        // Never more than the line has left.
        assertThat(RefundMath.left(o, 1, 1, 2, List.of(past(2, "226.00", true), past(1, "100.00", false), past(1, "13.00", false))))
                .isEqualByComparingTo("0.00");
    }

    @Test
    void aRefundIsSharedByValueAndNeverAboveWhatTheUnitsCost() {
        RefundMath.Order o = new RefundMath.Order(List.of(new RefundMath.Line(1, 1, d("100.00"), "FOOTWEAR_ADULT"),
                new RefundMath.Line(2, 1, d("50.00"), "FOOTWEAR_ADULT")), d("0.00"), List.of());
        var parts = RefundMath.split(o, Map.of(1L, 1, 2L, 1), d("10.00"));
        assertThat(parts.get(1L).amount()).isEqualByComparingTo("6.67");
        assertThat(parts.get(2L).amount()).isEqualByComparingTo("3.33");
        assertThat(RefundMath.split(o, Map.of(2L, 1), d("80.00")).get(2L).amount()).isEqualByComparingTo("50.00");
    }
}
