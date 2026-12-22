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

    /** Units of a line in one refund and what was given back for them. */
    public record Part(int quantity, BigDecimal amount) {
    }

    /** An earlier refund of a line. {@code gone}: the units were cancelled or came back, not only refunded. */
    public record Past(long itemId, int quantity, BigDecimal amount, boolean gone) {
    }

    /**
     * What is still to give back for {@code units} more units of a line that are cancelled or returned, when
     * {@code gone} units already were (D143). Earlier refunds count: each is spread over the units it was for,
     * and those are taken to be the next ones to go. So a pair staff refunded and then cancel gives nothing
     * more, and $10 off each of three pairs takes $10 off each. Never more than the line has left.
     */
    public static BigDecimal left(Order order, long itemId, int units, int gone, List<Past> past) {
        Line line = order.lines().stream().filter(l -> l.itemId() == itemId).findFirst().orElseThrow();
        BigDecimal[] given = new BigDecimal[line.quantity()];
        java.util.Arrays.fill(given, BigDecimal.ZERO);
        BigDecimal all = ZERO;
        int seen = 0;
        for (Past p : past) {
            if (p.itemId() != itemId) {
                continue;
            }
            all = all.add(p.amount());
            BigDecimal each = p.amount().divide(BigDecimal.valueOf(p.quantity()), EXACT);
            int from = Math.max(0, Math.min(seen, line.quantity() - p.quantity()));
            for (int i = from; i < Math.min(from + p.quantity(), given.length); i++) {
                given[i] = given[i].add(each);
            }
            if (p.gone()) {
                seen += p.quantity();
            }
        }
        BigDecimal one = items(order, Map.of(itemId, 1)).get(itemId);
        BigDecimal due = items(order, Map.of(itemId, units)).get(itemId);
        for (int i = gone; i < Math.min(gone + units, given.length); i++) {
            due = due.subtract(given[i].min(one));
        }
        BigDecimal rest = items(order, Map.of(itemId, line.quantity())).get(itemId).subtract(all);
        return due.setScale(2, RoundingMode.HALF_UP).min(rest).max(ZERO);
    }

    /**
     * Shares a refund of {@code amount} over the units it was for, by what was paid for them. A line never gets
     * more than its units cost: anything above that (delivery, goodwill) belongs to no line.
     */
    public static Map<Long, Part> split(Order order, Map<Long, Integer> units, BigDecimal amount) {
        Map<Long, BigDecimal> paid = items(order, units);
        BigDecimal total = paid.values().stream().reduce(ZERO, BigDecimal::add);
        BigDecimal left = amount.min(total);
        Map<Long, Part> out = new LinkedHashMap<>();
        for (var e : paid.entrySet()) {
            BigDecimal share = total.signum() == 0 ? ZERO
                    : left.multiply(e.getValue()).divide(total, EXACT).setScale(2, RoundingMode.HALF_UP);
            out.put(e.getKey(), new Part(units.get(e.getKey()), share));
            total = total.subtract(e.getValue());
            left = left.subtract(share);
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
