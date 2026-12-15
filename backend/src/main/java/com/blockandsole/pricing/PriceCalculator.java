package com.blockandsole.pricing;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Works out an order's totals in the order the spec sets (section 9). Pure arithmetic, no database:
 * <ol>
 *   <li>Active sale price (already in each line's unit price)</li>
 *   <li>Automatic promotion (Phase 10), then one coupon</li>
 *   <li>Rewards redemption (Phase 12)</li>
 *   <li>Shipping: standard is free at the threshold or more, after discounts</li>
 *   <li>Tax by destination, rounded half-up to the cent once per tax type on the order</li>
 *   <li>Gift card, as payment after tax (Phase 10)</li>
 * </ol>
 * The coupon discount is spread over the eligible lines in proportion to their value, leftover cents on
 * the last eligible line, so a later refund of one line is exact.
 */
public final class PriceCalculator {

    static final BigDecimal ZERO = money(BigDecimal.ZERO);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final MathContext EXACT = MathContext.DECIMAL64;

    private PriceCalculator() {
    }

    public enum Delivery { STANDARD, EXPRESS, PICKUP }

    /** One bag line. {@code unitPrice} is the price after any active sale. */
    public record Line(long key, long productId, long brandId, Set<Long> categoryIds, String taxCategory,
                       boolean release, BigDecimal unitPrice, int quantity) {
        BigDecimal subtotal() {
            return money(unitPrice.multiply(BigDecimal.valueOf(quantity)));
        }
    }

    /** A coupon's rules, already checked for dates, limits and who may use it. */
    public record CouponRule(long id, String code, String description, String type, BigDecimal value,
                             Integer buyQuantity, Integer getQuantity, BigDecimal minSpend, boolean includeReleases,
                             List<Target> targets) {
    }

    public record Target(String type, long id, boolean excluded) {
    }

    /** One tax type in the destination province, and the tax categories it does not apply to. */
    public record Tax(String type, BigDecimal rate, Set<String> exemptCategories) {
    }

    public record ShippingRates(BigDecimal standard, BigDecimal freeThreshold, BigDecimal express, BigDecimal pickup) {
    }

    public record Input(List<Line> lines, CouponRule coupon, Delivery delivery, ShippingRates shipping,
                        List<Tax> taxes) {
    }

    /** Why a coupon gives nothing on this bag. {@code amount}: money still to spend, or items to add. */
    public record CouponProblem(String code, BigDecimal amount) {
    }

    public record PricedLine(long key, int quantity, BigDecimal unitPrice, BigDecimal subtotal, BigDecimal discount,
                             BigDecimal net) {
    }

    public record TaxLine(String type, BigDecimal rate, BigDecimal amount) {
    }

    /**
     * {@code taxes} is empty when no destination was given. {@code freeShippingRemaining} is what is left
     * to spend for free standard delivery, or zero.
     */
    public record Quote(List<PricedLine> lines, BigDecimal subtotal, BigDecimal discount, BigDecimal merchandise,
                        BigDecimal shipping, BigDecimal shippingDiscount, List<TaxLine> taxes, BigDecimal tax,
                        BigDecimal total, CouponProblem couponProblem, BigDecimal freeShippingRemaining) {
    }

    public static Quote calculate(Input in) {
        List<Line> lines = in.lines();
        BigDecimal subtotal = lines.stream().map(Line::subtotal).reduce(ZERO, BigDecimal::add);

        // 2. Coupon.
        BigDecimal[] discounts = new BigDecimal[lines.size()];
        java.util.Arrays.fill(discounts, ZERO);
        CouponProblem problem = null;
        boolean freeShipping = false;
        CouponRule coupon = in.coupon();
        if (coupon != null) {
            List<Integer> eligible = new ArrayList<>();
            for (int i = 0; i < lines.size(); i++) {
                if (eligible(coupon, lines.get(i))) {
                    eligible.add(i);
                }
            }
            BigDecimal eligibleSubtotal = eligible.stream().map(i -> lines.get(i).subtotal()).reduce(ZERO, BigDecimal::add);
            if (eligible.isEmpty()) {
                problem = new CouponProblem("NOT_ELIGIBLE", null);
            } else if (subtotal.compareTo(coupon.minSpend()) < 0) {
                problem = new CouponProblem("MIN_SPEND", money(coupon.minSpend().subtract(subtotal)));
            } else {
                switch (coupon.type()) {
                    case "PERCENT" -> allocate(discounts, lines, eligible,
                            money(eligibleSubtotal.multiply(coupon.value()).divide(HUNDRED, EXACT)));
                    case "FIXED" -> allocate(discounts, lines, eligible, coupon.value().min(eligibleSubtotal));
                    case "FREE_SHIPPING" -> freeShipping = true;
                    case "BUY_X_GET_Y" -> {
                        BigDecimal free = buyXGetY(coupon, lines, eligible);
                        if (free == null) {
                            int units = eligible.stream().mapToInt(i -> lines.get(i).quantity()).sum();
                            problem = new CouponProblem("NEEDS_MORE_ITEMS",
                                    BigDecimal.valueOf(coupon.buyQuantity() + coupon.getQuantity() - units));
                        } else {
                            allocate(discounts, lines, eligible, free);
                        }
                    }
                    default -> throw new IllegalArgumentException("Unknown coupon type " + coupon.type());
                }
            }
        }

        List<PricedLine> priced = new ArrayList<>();
        BigDecimal discount = ZERO;
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            priced.add(new PricedLine(l.key(), l.quantity(), l.unitPrice(), l.subtotal(), discounts[i],
                    l.subtotal().subtract(discounts[i])));
            discount = discount.add(discounts[i]);
        }
        BigDecimal merchandise = subtotal.subtract(discount);

        // 4. Shipping.
        ShippingRates rates = in.shipping();
        BigDecimal shipping;
        BigDecimal remaining = ZERO;
        BigDecimal shippingDiscount = ZERO;
        switch (in.delivery()) {
            case EXPRESS -> shipping = money(rates.express());
            case PICKUP -> shipping = money(rates.pickup());
            default -> {
                if (merchandise.compareTo(rates.freeThreshold()) >= 0) {
                    shipping = ZERO;
                } else {
                    remaining = money(rates.freeThreshold().subtract(merchandise));
                    shipping = money(rates.standard());
                    if (freeShipping) {
                        shippingDiscount = shipping;
                        shipping = ZERO;
                    }
                }
            }
        }
        if (lines.isEmpty()) {
            shipping = ZERO;
            remaining = money(rates.freeThreshold());
        }

        // 5. Tax, once per tax type. Shipping is taxed in the same share as the goods it carries.
        List<TaxLine> taxes = new ArrayList<>();
        BigDecimal tax = ZERO;
        for (Tax t : in.taxes()) {
            BigDecimal taxableGoods = ZERO;
            for (int i = 0; i < lines.size(); i++) {
                if (!t.exemptCategories().contains(lines.get(i).taxCategory())) {
                    taxableGoods = taxableGoods.add(priced.get(i).net());
                }
            }
            BigDecimal taxableShipping = merchandise.signum() == 0
                    ? shipping
                    : shipping.multiply(taxableGoods).divide(merchandise, EXACT);
            BigDecimal amount = money(taxableGoods.add(taxableShipping).multiply(t.rate()));
            taxes.add(new TaxLine(t.type(), t.rate(), amount));
            tax = tax.add(amount);
        }
        BigDecimal total = merchandise.add(shipping).add(tax);
        return new Quote(priced, subtotal, discount, merchandise, shipping, shippingDiscount, taxes, tax, total,
                problem, remaining);
    }

    /** Releases are left out unless the coupon allows them; then excluded targets, then included ones. */
    static boolean eligible(CouponRule coupon, Line line) {
        if (line.release() && !coupon.includeReleases()) {
            return false;
        }
        boolean anyIncluded = false;
        boolean included = false;
        for (Target t : coupon.targets()) {
            boolean matches = switch (t.type()) {
                case "PRODUCT" -> line.productId() == t.id();
                case "BRAND" -> line.brandId() == t.id();
                case "CATEGORY" -> line.categoryIds().contains(t.id());
                default -> false;
            };
            if (t.excluded() && matches) {
                return false;
            }
            if (!t.excluded()) {
                anyIncluded = true;
                included |= matches;
            }
        }
        return !anyIncluded || included;
    }

    /** Every (buy + get) eligible units earn {@code get} cheapest units at {@code value}% off. Null: not enough. */
    private static BigDecimal buyXGetY(CouponRule coupon, List<Line> lines, List<Integer> eligible) {
        List<BigDecimal> units = new ArrayList<>();
        for (int i : eligible) {
            for (int q = 0; q < lines.get(i).quantity(); q++) {
                units.add(lines.get(i).unitPrice());
            }
        }
        int group = coupon.buyQuantity() + coupon.getQuantity();
        int free = units.size() / group * coupon.getQuantity();
        if (free == 0) {
            return null;
        }
        units.sort(Comparator.naturalOrder());
        BigDecimal sum = units.subList(0, free).stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        return money(sum.multiply(coupon.value()).divide(HUNDRED, EXACT));
    }

    /** Spreads {@code amount} over the eligible lines by value; cents left by rounding down go on the last. */
    private static void allocate(BigDecimal[] discounts, List<Line> lines, List<Integer> eligible, BigDecimal amount) {
        BigDecimal base = eligible.stream().map(i -> lines.get(i).subtotal()).reduce(ZERO, BigDecimal::add);
        if (base.signum() == 0 || amount.signum() == 0) {
            return;
        }
        BigDecimal left = amount;
        for (int n = 0; n < eligible.size(); n++) {
            int i = eligible.get(n);
            BigDecimal share = n == eligible.size() - 1
                    ? left
                    : amount.multiply(lines.get(i).subtotal()).divide(base, 2, RoundingMode.DOWN);
            discounts[i] = share;
            left = left.subtract(share);
        }
    }

    static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    /** Lets callers check a map of exemptions without nulls. */
    static Set<String> exempt(Map<String, Set<String>> exemptions, String type) {
        return exemptions.getOrDefault(type, Set.of());
    }
}
