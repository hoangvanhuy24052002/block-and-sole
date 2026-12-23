package com.blockandsole.pricing;

import com.blockandsole.pricing.PriceCalculator.CouponRule;
import com.blockandsole.pricing.PriceCalculator.Delivery;
import com.blockandsole.pricing.PriceCalculator.Line;
import com.blockandsole.pricing.PriceCalculator.Quote;
import com.blockandsole.pricing.PriceCalculator.ShippingPerk;
import com.blockandsole.pricing.PriceCalculator.ShippingRates;
import com.blockandsole.pricing.PriceCalculator.Tax;
import com.blockandsole.rewards.RewardsService;
import com.blockandsole.rewards.RewardsService.Member;
import com.blockandsole.settings.SettingService;
import com.blockandsole.shared.error.ApiException;
import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Loads what {@link PriceCalculator} needs: tax rates in force, exemptions, delivery prices and the
 * categories of each product. The server always works prices out itself; nothing from the browser.
 */
@Service
public class PricingService {

    /** Canadian provinces and territories. Canada only at launch (spec section 9). */
    public static final Set<String> PROVINCES =
            Set.of("AB", "BC", "MB", "NB", "NL", "NS", "NT", "NU", "ON", "PE", "QC", "SK", "YT");
    /** Tax dates follow the store's home time zone. */
    static final ZoneId STORE_ZONE = ZoneId.of("America/Toronto");

    private final JdbcClient jdbc;
    private final SettingService settings;
    private final Clock clock;
    private final PromotionService promotions;
    private final RewardsService rewards;

    PricingService(JdbcClient jdbc, SettingService settings, Clock clock, PromotionService promotions, RewardsService rewards) {
        this.rewards = rewards;
        this.jdbc = jdbc;
        this.settings = settings;
        this.clock = clock;
        this.promotions = promotions;
    }

    /**
     * Prices lines with the automatic promotions running now. {@code province} null: no tax yet (the bag before
     * a destination is chosen). {@code member}: who is shopping; signed-in customers also get members-only
     * promotions, their level's offers and delivery perks. {@code rewardPoints}: points the customer wants to
     * spend (rewards members only); the quote says how many it could take.
     */
    @Transactional(readOnly = true)
    public Quote quote(List<Line> lines, CouponRule coupon, Delivery delivery, String province, Member member,
                       int rewardPoints) {
        List<Tax> taxes = province == null ? List.of() : taxes(province);
        List<CouponRule> running = lines.isEmpty() ? List.of() : promotions.running(member.signedIn(), member.rank());
        PriceCalculator.Reward reward = null;
        if (member.level() != null) {
            RewardsService.Program p = rewards.program();
            reward = new PriceCalculator.Reward(p.redeemPoints(), p.redeemValue(), p.maxPercent(), member.balance(),
                    Math.max(0, rewardPoints));
        }
        ShippingPerk perk = member.level() == null ? ShippingPerk.NONE
                : member.level().freeExpress() ? ShippingPerk.STANDARD_AND_EXPRESS
                : member.level().freeStandard() ? ShippingPerk.STANDARD : ShippingPerk.NONE;
        return PriceCalculator.calculate(new PriceCalculator.Input(lines, coupon, delivery, shippingRates(), taxes, running,
                reward, perk));
    }

    @Transactional(readOnly = true)
    public ShippingRates shippingRates() {
        return new ShippingRates(settings.decimal("shipping.standard-price"), settings.decimal("shipping.free-threshold"),
                settings.decimal("shipping.express-price"), settings.decimal("shipping.pickup-price"));
    }

    /** Tax types in force today in a province, each with the tax categories exempt from it. */
    @Transactional(readOnly = true)
    public List<Tax> taxes(String province) {
        if (!PROVINCES.contains(province)) {
            throw ApiException.notFound("Province");
        }
        Date today = Date.valueOf(LocalDate.ofInstant(clock.instant(), STORE_ZONE));
        Map<String, Set<String>> exempt = new HashMap<>();
        jdbc.sql("""
                        SELECT tax_type, tax_category FROM tax_exemption
                        WHERE province = :p AND effective_from <= :d AND (effective_to IS NULL OR effective_to > :d)
                        """)
                .param("p", province).param("d", today)
                .query((rs, n) -> exempt.computeIfAbsent(rs.getString("tax_type"), k -> new HashSet<>())
                        .add(rs.getString("tax_category")))
                .list();
        return jdbc.sql("""
                        SELECT tax_type, rate FROM (
                            -- The newest rate of each tax counts, also when nobody gave the one before it an end date.
                            SELECT DISTINCT ON (tax_type) tax_type, rate FROM tax_rate
                            WHERE province = :p AND effective_from <= :d AND (effective_to IS NULL OR effective_to > :d)
                            ORDER BY tax_type, effective_from DESC) current
                        ORDER BY CASE tax_type WHEN 'GST' THEN 1 WHEN 'HST' THEN 2 ELSE 3 END
                        """)
                .param("p", province).param("d", today)
                .query((rs, n) -> new Tax(rs.getString("tax_type"), rs.getBigDecimal("rate"),
                        Set.copyOf(PriceCalculator.exempt(exempt, rs.getString("tax_type")))))
                .list();
    }

    /** Where a pickup order is taxed: the store's province (spec section 9). */
    @Transactional(readOnly = true)
    public String storeProvince(long locationId) {
        return jdbc.sql("SELECT province FROM location WHERE id = :id AND type = 'STORE' AND active AND offers_pickup AND province IS NOT NULL")
                .param("id", locationId).query(String.class).optional()
                .orElseThrow(() -> ApiException.notFound("Store"));
    }

    /** Each product's categories, with their parents, so a coupon for "Men" covers "Men / Running". */
    @Transactional(readOnly = true)
    public Map<Long, Set<Long>> categoryIds(Collection<Long> productIds) {
        Map<Long, Set<Long>> result = new LinkedHashMap<>();
        if (productIds.isEmpty()) {
            return result;
        }
        jdbc.sql("""
                        SELECT DISTINCT pc.product_id, a.id
                        FROM product_category pc
                        JOIN category c ON c.id = pc.category_id
                        JOIN category a ON c.path = a.path OR c.path LIKE a.path || '/%'
                        WHERE pc.product_id IN (:ids)
                        """)
                .param("ids", productIds)
                .query((rs, n) -> result.computeIfAbsent(rs.getLong(1), k -> new HashSet<>()).add(rs.getLong(2)))
                .list();
        return result;
    }
}
