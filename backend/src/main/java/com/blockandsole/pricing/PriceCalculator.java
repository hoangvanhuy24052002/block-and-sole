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
 *   <li>Automatic promotion, then one coupon. At most one promotion applies: the one that saves the most.
 *       A coupon not marked stackable is not combined with a promotion; the customer gets whichever of the
 *       two saves more (D66).</li>
 *   <li>Rewards: whole reward steps, at most a share of the merchandise after discounts (Phase 12, D79)</li>
 *   <li>Shipping: standard is free at the threshold or more, judged after discounts but before rewards, so spending
 *       points never costs free delivery. Member levels can make standard or express free (D80).</li>
 *   <li>Tax by destination, rounded half-up to the cent once per tax type on the order</li>
 *   <li>Gift card, as payment after tax (Phase 10)</li>
 * </ol>
 * Each discount is spread over the eligible lines in proportion to their value, leftover cents on the last
 * eligible line, so a later refund of one line is exact. A coupon after a promotion works on what is left of
 * each line after the promotion; its minimum spend is still judged on the subtotal after sale prices.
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

    /**
     * A coupon's or automatic promotion's rules, already checked for dates, limits and who may use it. A
     * promotion has no code; its {@code description} is the name shoppers see. {@code stackable}: a coupon that
     * may be combined with a promotion.
     */
    public record CouponRule(long id, String code, String description, String type, BigDecimal value,
                             Integer buyQuantity, Integer getQuantity, BigDecimal minSpend, boolean includeReleases,
                             List<Target> targets, boolean stackable) {

        public CouponRule(long id, String code, String description, String type, BigDecimal value, Integer buyQuantity,
                          Integer getQuantity, BigDecimal minSpend, boolean includeReleases, List<Target> targets) {
            this(id, code, description, type, value, buyQuantity, getQuantity, minSpend, includeReleases, targets, false);
        }
    }

    public record Target(String type, long id, boolean excluded) {
    }

    /** One tax type in the destination province, and the tax categories it does not apply to. */
    public record Tax(String type, BigDecimal rate, Set<String> exemptCategories) {
    }

    public record ShippingRates(BigDecimal standard, BigDecimal freeThreshold, BigDecimal express, BigDecimal pickup) {
    }

    /**
     * Points the customer wants to spend: {@code requested} points of the {@code available} balance, in steps of
     * {@code stepPoints} worth {@code stepValue} each, on at most {@code maxPercent}% of the merchandise.
     */
    public record Reward(int stepPoints, BigDecimal stepValue, int maxPercent, int available, int requested) {
    }

    /** Free delivery that comes with a member level. */
    public enum ShippingPerk { NONE, STANDARD, STANDARD_AND_EXPRESS }

    /** {@code promotions}: the automatic promotions running now that this customer may get. {@code reward} may be null. */
    public record Input(List<Line> lines, CouponRule coupon, Delivery delivery, ShippingRates shipping,
                        List<Tax> taxes, List<CouponRule> promotions, Reward reward, ShippingPerk perk) {

        public Input(List<Line> lines, CouponRule coupon, Delivery delivery, ShippingRates shipping, List<Tax> taxes) {
            this(lines, coupon, delivery, shipping, taxes, List.of());
        }

        public Input(List<Line> lines, CouponRule coupon, Delivery delivery, ShippingRates shipping, List<Tax> taxes,
                     List<CouponRule> promotions) {
            this(lines, coupon, delivery, shipping, taxes, promotions, null, ShippingPerk.NONE);
        }
    }

    /** The promotion that applied. {@code discount} is its part of the order discount (zero for free delivery). */
    public record AppliedPromotion(long id, String name, BigDecimal discount) {
    }

    /** Why a coupon gives nothing on this bag. {@code amount}: money still to spend, or items to add. */
    public record CouponProblem(String code, BigDecimal amount) {
    }

    public record PricedLine(long key, int quantity, BigDecimal unitPrice, BigDecimal subtotal, BigDecimal discount,
                             BigDecimal net) {
    }

    public record TaxLine(String type, BigDecimal rate, BigDecimal amount) {
    }

    /** Points spent: {@code points} taking {@code discount} off; {@code maxPoints} is the most this order can take now. */
    public record AppliedReward(int points, BigDecimal discount, int maxPoints) {
        static final AppliedReward NONE = new AppliedReward(0, ZERO, 0);
    }

    /**
     * {@code taxes} is empty when no destination was given. {@code freeShippingRemaining} is what is left
     * to spend for free standard delivery, or zero. {@code discount} covers the promotion, the coupon and the
     * rewards; {@code reward} says what the points took off. {@code shippingPerk}: a member level made delivery free.
     */
    public record Quote(List<PricedLine> lines, BigDecimal subtotal, BigDecimal discount, BigDecimal merchandise,
                        BigDecimal shipping, BigDecimal shippingDiscount, List<TaxLine> taxes, BigDecimal tax,
                        BigDecimal total, CouponProblem couponProblem, BigDecimal freeShippingRemaining,
                        AppliedPromotion promotion, BigDecimal couponDiscount, AppliedReward reward, boolean shippingPerk) {

        /**
         * Goods after offers plus delivery (rewards left out); used to choose between offers. Savings alone would
         * miss that a small discount can cost the free delivery that a bigger bag had earned (D145).
         */
        BigDecimal costWithDelivery() {
            return merchandise.add(reward.discount()).add(shipping);
        }
    }

    /** One rule applied to the lines: a discount per line, free delivery, or why it gives nothing. */
    private record Applied(BigDecimal[] discounts, boolean freeShipping, CouponProblem problem) {
    }

    public static Quote calculate(Input in) {
        CouponRule coupon = in.coupon();
        Quote best = evaluate(in, null, coupon);
        Quote couponOnly = best;
        for (CouponRule promotion : in.promotions()) {
            boolean combine = coupon != null && coupon.stackable();
            Quote q = evaluate(in, promotion, combine ? coupon : null);
            if (q != null && q.costWithDelivery().compareTo(best.costWithDelivery()) < 0) {
                best = q;
            }
        }
        if (coupon != null && best != couponOnly && !coupon.stackable()) {
            // The promotion won over a code that may not be combined with it: say why the code gives nothing.
            CouponProblem why = couponOnly.couponProblem() != null ? couponOnly.couponProblem()
                    : new CouponProblem("BETTER_OFFER", null);
            best = withCouponProblem(best, why);
        }
        return best;
    }

    private static Quote withCouponProblem(Quote q, CouponProblem problem) {
        return new Quote(q.lines(), q.subtotal(), q.discount(), q.merchandise(), q.shipping(), q.shippingDiscount(),
                q.taxes(), q.tax(), q.total(), problem, q.freeShippingRemaining(), q.promotion(), q.couponDiscount(),
                q.reward(), q.shippingPerk());
    }

    /** Prices the order with one promotion (or none) and the coupon (or none). Null: the promotion does not apply. */
    private static Quote evaluate(Input in, CouponRule promotion, CouponRule coupon) {
        List<Line> lines = in.lines();
        BigDecimal subtotal = lines.stream().map(Line::subtotal).reduce(ZERO, BigDecimal::add);
        BigDecimal[] base = new BigDecimal[lines.size()];
        for (int i = 0; i < lines.size(); i++) {
            base[i] = lines.get(i).subtotal();
        }

        // 2a. Automatic promotion.
        BigDecimal[] promoDiscounts = zeros(lines.size());
        boolean freeShipping = false;
        AppliedPromotion applied = null;
        if (promotion != null) {
            Applied a = apply(promotion, lines, base, subtotal);
            if (a.problem() != null || lines.isEmpty()) {
                return null;
            }
            promoDiscounts = a.discounts();
            freeShipping = a.freeShipping();
            BigDecimal amount = java.util.Arrays.stream(promoDiscounts).reduce(ZERO, BigDecimal::add);
            applied = new AppliedPromotion(promotion.id(), promotion.description(), amount);
            for (int i = 0; i < lines.size(); i++) {
                base[i] = base[i].subtract(promoDiscounts[i]);
            }
        }

        // 2b. One coupon, on what the promotion left.
        BigDecimal[] couponDiscounts = zeros(lines.size());
        CouponProblem problem = null;
        if (coupon != null) {
            Applied a = apply(coupon, lines, base, subtotal);
            if (a.problem() != null) {
                problem = a.problem();
            } else {
                couponDiscounts = a.discounts();
                freeShipping |= a.freeShipping();
            }
        }
        BigDecimal couponDiscount = java.util.Arrays.stream(couponDiscounts).reduce(ZERO, BigDecimal::add);
        BigDecimal[] discounts = new BigDecimal[lines.size()];
        for (int i = 0; i < lines.size(); i++) {
            discounts[i] = promoDiscounts[i].add(couponDiscounts[i]);
        }
        BigDecimal offersMerchandise = subtotal.subtract(java.util.Arrays.stream(discounts).reduce(ZERO, BigDecimal::add));

        // 3. Rewards: whole steps, capped by the balance and by a share of what is left after the offers.
        AppliedReward reward = AppliedReward.NONE;
        Reward r = in.reward();
        if (r != null && !lines.isEmpty() && r.stepPoints() > 0 && r.stepValue().signum() > 0) {
            BigDecimal capped = offersMerchandise.multiply(BigDecimal.valueOf(r.maxPercent())).divide(HUNDRED, EXACT);
            int byCap = capped.divide(r.stepValue(), 0, RoundingMode.DOWN).intValue();
            int maxSteps = Math.max(0, Math.min(byCap, r.available() / r.stepPoints()));
            int steps = Math.max(0, Math.min(maxSteps, r.requested() / r.stepPoints()));
            BigDecimal amount = money(r.stepValue().multiply(BigDecimal.valueOf(steps)));
            if (steps > 0) {
                BigDecimal[] rewardDiscounts = zeros(lines.size());
                BigDecimal[] left = new BigDecimal[lines.size()];
                List<Integer> all = new ArrayList<>();
                for (int i = 0; i < lines.size(); i++) {
                    left[i] = base[i].subtract(couponDiscounts[i]);
                    all.add(i);
                }
                allocate(rewardDiscounts, left, all, amount);
                for (int i = 0; i < lines.size(); i++) {
                    discounts[i] = discounts[i].add(rewardDiscounts[i]);
                }
            }
            reward = new AppliedReward(steps * r.stepPoints(), steps > 0 ? amount : ZERO, maxSteps * r.stepPoints());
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
        ShippingPerk perk = in.perk() == null ? ShippingPerk.NONE : in.perk();
        BigDecimal shipping;
        BigDecimal remaining = ZERO;
        BigDecimal shippingDiscount = ZERO;
        boolean perkUsed = false;
        switch (in.delivery()) {
            case EXPRESS -> {
                shipping = money(rates.express());
                if (perk == ShippingPerk.STANDARD_AND_EXPRESS && shipping.signum() > 0) {
                    shippingDiscount = shipping;
                    shipping = ZERO;
                    perkUsed = true;
                }
            }
            case PICKUP -> shipping = money(rates.pickup());
            default -> {
                if (offersMerchandise.compareTo(rates.freeThreshold()) >= 0) {
                    shipping = ZERO;
                } else {
                    shipping = money(rates.standard());
                    if (perk != ShippingPerk.NONE) {
                        shippingDiscount = shipping;
                        shipping = ZERO;
                        perkUsed = shippingDiscount.signum() > 0;
                    } else {
                        remaining = money(rates.freeThreshold().subtract(offersMerchandise));
                        if (freeShipping) {
                            shippingDiscount = shipping;
                            shipping = ZERO;
                        }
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
                problem, remaining, applied, couponDiscount, reward, perkUsed);
    }

    /**
     * Applies one rule to {@code base} (what is left of each line so far). Minimum spend is judged on the
     * subtotal after sale prices.
     */
    private static Applied apply(CouponRule rule, List<Line> lines, BigDecimal[] base, BigDecimal subtotal) {
        BigDecimal[] discounts = zeros(lines.size());
        List<Integer> eligible = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            if (eligible(rule, lines.get(i))) {
                eligible.add(i);
            }
        }
        if (eligible.isEmpty()) {
            return new Applied(discounts, false, new CouponProblem("NOT_ELIGIBLE", null));
        }
        if (subtotal.compareTo(rule.minSpend()) < 0) {
            return new Applied(discounts, false, new CouponProblem("MIN_SPEND", money(rule.minSpend().subtract(subtotal))));
        }
        BigDecimal eligibleBase = eligible.stream().map(i -> base[i]).reduce(ZERO, BigDecimal::add);
        switch (rule.type()) {
            case "PERCENT" -> allocate(discounts, base, eligible,
                    money(eligibleBase.multiply(rule.value()).divide(HUNDRED, EXACT)));
            case "FIXED" -> allocate(discounts, base, eligible, rule.value().min(eligibleBase));
            case "FREE_SHIPPING" -> {
                return new Applied(discounts, true, null);
            }
            case "BUY_X_GET_Y" -> {
                BigDecimal free = buyXGetY(rule, lines, base, eligible);
                if (free == null) {
                    int units = eligible.stream().mapToInt(i -> lines.get(i).quantity()).sum();
                    return new Applied(discounts, false, new CouponProblem("NEEDS_MORE_ITEMS",
                            BigDecimal.valueOf(rule.buyQuantity() + rule.getQuantity() - units)));
                }
                allocate(discounts, base, eligible, free);
            }
            default -> throw new IllegalArgumentException("Unknown rule type " + rule.type());
        }
        return new Applied(discounts, false, null);
    }

    private static BigDecimal[] zeros(int n) {
        BigDecimal[] a = new BigDecimal[n];
        java.util.Arrays.fill(a, ZERO);
        return a;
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
    private static BigDecimal buyXGetY(CouponRule coupon, List<Line> lines, BigDecimal[] base, List<Integer> eligible) {
        List<BigDecimal> units = new ArrayList<>();
        for (int i : eligible) {
            // What is left of one unit after any promotion (the sale price when there is none).
            BigDecimal unit = base[i].divide(BigDecimal.valueOf(lines.get(i).quantity()), 2, RoundingMode.HALF_UP);
            for (int q = 0; q < lines.get(i).quantity(); q++) {
                units.add(unit);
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

    /**
     * Spreads {@code amount} over the eligible lines by value. Cents left by rounding down go on the last line that
     * can take them: a line never gets more off than it is worth, so free items get nothing.
     */
    private static void allocate(BigDecimal[] discounts, BigDecimal[] weights, List<Integer> eligible, BigDecimal amount) {
        BigDecimal base = eligible.stream().map(i -> weights[i]).reduce(ZERO, BigDecimal::add);
        if (base.signum() == 0 || amount.signum() == 0) {
            return;
        }
        BigDecimal total = amount.min(base);
        BigDecimal left = total;
        for (int i : eligible) {
            discounts[i] = total.multiply(weights[i]).divide(base, 2, RoundingMode.DOWN);
            left = left.subtract(discounts[i]);
        }
        for (int n = eligible.size() - 1; n >= 0 && left.signum() > 0; n--) {
            int i = eligible.get(n);
            BigDecimal more = left.min(weights[i].subtract(discounts[i]));
            discounts[i] = discounts[i].add(more);
            left = left.subtract(more);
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
