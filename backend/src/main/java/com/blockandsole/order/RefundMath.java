package com.blockandsole.order;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a customer actually paid for some units of an order (spec section 15): the line's merchandise after
 * every discount, plus that merchandise's share of each tax the order charged. Taxes are shared out the way
 * {@code PriceCalculator} charged them: each tax type applies to the lines whose tax category it does not
 * exempt, and delivery is taxed in the same share as the goods it carries. Pure arithmetic, no database.
 */
public final class RefundMath {

    private static final MathContext EXACT = MathContext.DECIMAL128;
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

    private RefundMath() {
    }

    /** One order line as it was charged. {@code lineTotal} is after discounts, for all {@code quantity} units. */
    public record Line(long itemId, int quantity, BigDecimal lineTotal, String taxCategory) {
    }

    /** One tax charged on the order and the tax categories it did not apply to. */
    public record Tax(String type, BigDecimal amount, Set<String> exemptCategories) {
    }

    /** The order as charged: every line (cancelled units included, since tax was charged on them), delivery, taxes. */
    public record Order(List<Line> lines, BigDecimal shipping, List<Tax> taxes) {
    }

    /**
     * What was paid for {@code units} of each line (item id to units), rounded half-up to the cent per line.
     * Lines not in the map are left out.
     */
    public static Map<Long, BigDecimal> items(Order order, Map<Long, Integer> units) {
        BigDecimal merchandise = merchandise(order);
        Map<Long, BigDecimal> out = new LinkedHashMap<>();
        for (Line line : order.lines()) {
            Integer u = units.get(line.itemId());
            if (u == null || u <= 0) {
                continue;
            }
            BigDecimal goods = line.lineTotal().multiply(BigDecimal.valueOf(Math.min(u, line.quantity())))
                    .divide(BigDecimal.valueOf(line.quantity()), EXACT);
            BigDecimal paid = goods;
            for (Tax t : order.taxes()) {
                if (!t.exemptCategories().contains(line.taxCategory())) {
                    BigDecimal base = base(order, t, merchandise);
                    if (base.signum() > 0) {
                        paid = paid.add(t.amount().multiply(goods).divide(base, EXACT));
                    }
                }
            }
            out.put(line.itemId(), paid.setScale(2, RoundingMode.HALF_UP));
        }
        return out;
    }

    /** The delivery charge with its share of each tax, rounded half-up to the cent. */
    public static BigDecimal delivery(Order order) {
        if (order.shipping().signum() == 0) {
            return ZERO;
        }
        BigDecimal merchandise = merchandise(order);
        BigDecimal paid = order.shipping();
        for (Tax t : order.taxes()) {
            BigDecimal base = base(order, t, merchandise);
            if (base.signum() > 0 && merchandise.signum() > 0) {
                BigDecimal taxedShipping = order.shipping().multiply(taxableGoods(order, t)).divide(merchandise, EXACT);
                paid = paid.add(t.amount().multiply(taxedShipping).divide(base, EXACT));
            }
        }
        return paid.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal merchandise(Order order) {
        return order.lines().stream().map(Line::lineTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal taxableGoods(Order order, Tax t) {
        return order.lines().stream().filter(l -> !t.exemptCategories().contains(l.taxCategory()))
                .map(Line::lineTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** What tax {@code t} was charged on: its taxable goods plus their share of delivery. */
    private static BigDecimal base(Order order, Tax t, BigDecimal merchandise) {
        BigDecimal goods = taxableGoods(order, t);
        if (merchandise.signum() == 0) {
            return goods;
        }
        return goods.add(order.shipping().multiply(goods).divide(merchandise, EXACT));
    }
}
