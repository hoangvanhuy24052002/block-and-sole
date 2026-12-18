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
}
