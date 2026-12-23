package com.blockandsole.cart;

import com.blockandsole.cart.CartApi.AddItemRequest;
import com.blockandsole.cart.CartApi.CartLine;
import com.blockandsole.cart.CartApi.CartView;
import com.blockandsole.cart.CartApi.UpdateItemRequest;
import com.blockandsole.catalog.ImageUrls;
import com.blockandsole.catalog.ProductDetailService;
import com.blockandsole.cart.CartApi.CouponView;
import com.blockandsole.cart.CartApi.EstimateView;
import com.blockandsole.pricing.CouponService;
import com.blockandsole.pricing.CouponService.CouponCheck;
import com.blockandsole.pricing.CouponService.CouponCustomer;
import com.blockandsole.pricing.PriceCalculator;
import com.blockandsole.pricing.PriceCalculator.CouponRule;
import com.blockandsole.pricing.PriceCalculator.Delivery;
import com.blockandsole.pricing.PriceCalculator.Quote;
import com.blockandsole.pricing.PricingService;
import com.blockandsole.release.ReleaseService;
import com.blockandsole.rewards.RewardsService;
import com.blockandsole.rewards.RewardsService.Member;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The bag (spec section 9). A signed-in customer has one bag; a guest's bag is found by the hash of the
 * random ID in its cookie, and is combined into the account's bag at sign-in.
 * <ul>
 *   <li>Adding to the bag never reserves stock (spec section 10); it only checks there is enough now.</li>
 *   <li>Prices always come from the catalogue at read time. Each line remembers the price the customer
 *       last saw, so a change can be explained.</li>
 *   <li>Every write locks the bag row first, so two tabs changing one bag cannot pass the limits.</li>
 * </ul>
 */
@Service
public class CartService {

    public static final int MAX_QUANTITY = 10;
    public static final int MAX_LINES = 50;
    public static final Duration GUEST_CART_LIFETIME = Duration.ofDays(30);
    private static final Logger log = LoggerFactory.getLogger(CartService.class);

    private final JdbcClient jdbc;
    private final ImageUrls images;
    private final Clock clock;
    private final PricingService pricing;
    private final CouponService coupons;
    private final RewardsService rewards;
    private final ReleaseService releases;

    CartService(JdbcClient jdbc, ImageUrls images, Clock clock, PricingService pricing, CouponService coupons,
                RewardsService rewards, ReleaseService releases) {
        this.rewards = rewards;
        this.releases = releases;
        this.jdbc = jdbc;
        this.images = images;
        this.clock = clock;
        this.pricing = pricing;
        this.coupons = coupons;
    }

    /** Whose bag: a signed-in account, or a guest identified by the SHA-256 of its cookie value. */
    public record CartOwner(Long userId, String guestHash) {
        public static CartOwner user(long userId) {
            return new CartOwner(userId, null);
        }

        public static CartOwner guest(String guestHash) {
            return new CartOwner(null, guestHash);
        }

        public static CartOwner none() {
            return new CartOwner(null, null);
        }

        boolean isNone() {
            return userId == null && guestHash == null;
        }
    }

    private record Sku(long variantId, long productId, long colourwayId, String status, boolean listed, boolean active,
                       BigDecimal price, int available) {
        boolean buyable() {
            return listed && active && "ACTIVE".equals(status);
        }
    }

    private record Line(long id, long variantId, int quantity, boolean savedForLater) {
    }

    @Transactional
    public CartView get(CartOwner owner) {
        Optional<Long> cartId = find(owner, false);
        cartId.ifPresent(id -> jdbc.sql("""
                        UPDATE cart SET updated_at = now() WHERE id = :id AND updated_at < now() - INTERVAL '1 day'
                        """).param("id", id).update()); // keeps an active guest bag from being cleaned up
        return view(cartId.orElse(null));
    }

    @Transactional
    public CartView add(CartOwner owner, AddItemRequest request) {
        // A release opens on the server clock: open anything due before looking at the product (D81).
        releases.openDue();
        Sku sku = sku(request.sku(), owner.userId());
        if ("COMING_SOON".equals(sku.status()) && sku.listed() && sku.active()) {
            releases.checkBag(sku.colourwayId(), sku.variantId(), owner.userId(), request.quantityOrOne());
            throw new ApiException(ErrorCode.RELEASE_CLOSED, "This style is not released yet.");
        }
        if (!sku.buyable()) {
            throw ApiException.notFound("Product");
        }
        long cartId = findOrCreate(owner);
        Optional<Line> existing = lineForVariant(cartId, sku.variantId());
        int quantity = existing.map(Line::quantity).orElse(0) + request.quantityOrOne();
        checkQuantity(quantity, existing.map(Line::quantity).orElse(0), sku.available());
        releases.checkBag(sku.colourwayId(), sku.variantId(), owner.userId(),
                colourwayQuantity(cartId, sku.colourwayId(), existing.map(Line::id).orElse(-1L)) + quantity);
        if (existing.isPresent()) {
            jdbc.sql("""
                            UPDATE cart_item SET quantity = :q, saved_for_later = FALSE, price_seen = :price, updated_at = now()
                            WHERE id = :id
                            """)
                    .param("q", quantity).param("price", sku.price()).param("id", existing.get().id()).update();
        } else {
            checkLineLimit(cartId);
            jdbc.sql("""
                            INSERT INTO cart_item (cart_id, variant_id, quantity, price_seen) VALUES (:cart, :v, :q, :price)
                            """)
                    .param("cart", cartId).param("v", sku.variantId()).param("q", quantity).param("price", sku.price())
                    .update();
        }
        touch(cartId);
        return view(cartId);
    }

    @Transactional
    public CartView update(CartOwner owner, long itemId, UpdateItemRequest request) {
        long cartId = find(owner, true).orElseThrow(() -> ApiException.notFound("Bag item"));
        Line line = line(cartId, itemId);
        long variantId = line.variantId();
        boolean saved = request.savedForLater() != null ? request.savedForLater() : line.savedForLater();
        int quantity = request.quantity() != null ? request.quantity() : line.quantity();

        if (request.sku() != null && !request.sku().isBlank()) {
            Sku target = sku(request.sku(), owner.userId());
            long productId = jdbc.sql("""
                            SELECT c.product_id FROM product_variant v JOIN colourway c ON c.id = v.colourway_id WHERE v.id = :v
                            """).param("v", variantId).query(Long.class).single();
            if (target.productId() != productId || !target.buyable()) {
                throw ApiException.notFound("Size");
            }
            if (target.variantId() != variantId) {
                Optional<Line> other = lineForVariant(cartId, target.variantId());
                if (other.isPresent()) {
                    // The new size is already in the bag: combine the two lines.
                    int combined = other.get().quantity() + quantity;
                    checkQuantity(combined, other.get().quantity(), target.available());
                    if (!saved || !other.get().savedForLater()) {
                        releases.checkBag(target.colourwayId(), target.variantId(), owner.userId(), colourwayQuantity(cartId,
                                target.colourwayId(), List.of(line.id(), other.get().id())) + combined);
                    }
                    jdbc.sql("DELETE FROM cart_item WHERE id = :id").param("id", line.id()).update();
                    jdbc.sql("""
                                    UPDATE cart_item SET quantity = :q, saved_for_later = :saved, price_seen = :price,
                                        updated_at = now() WHERE id = :id
                                    """)
                            .param("q", combined).param("saved", saved && other.get().savedForLater())
                            .param("price", target.price()).param("id", other.get().id()).update();
                    touch(cartId);
                    return view(cartId);
                }
                checkQuantity(quantity, 0, target.available());
                variantId = target.variantId();
            } else {
                checkQuantity(quantity, line.quantity(), target.available());
            }
            if (!saved) {
                releases.checkBag(target.colourwayId(), target.variantId(), owner.userId(),
                        colourwayQuantity(cartId, target.colourwayId(), List.of(line.id())) + quantity);
            }
            updateLine(line.id(), variantId, quantity, saved, target.price());
        } else {
            Sku current = skuById(variantId, owner.userId());
            if (request.quantity() != null) {
                checkQuantity(quantity, line.quantity(), current.buyable() ? current.available() : 0);
            }
            boolean grows = (request.quantity() != null && quantity > line.quantity())
                    || (line.savedForLater() && !saved);
            if (grows && !saved) {
                releases.checkBag(current.colourwayId(), current.variantId(), owner.userId(),
                        colourwayQuantity(cartId, current.colourwayId(), List.of(line.id())) + quantity);
            }
            updateLine(line.id(), variantId, quantity, saved,
                    current.price() != null ? current.price() : priceSeen(line.id()));
        }
        touch(cartId);
        return view(cartId);
    }

    @Transactional
    public CartView remove(CartOwner owner, long itemId) {
        long cartId = find(owner, true).orElseThrow(() -> ApiException.notFound("Bag item"));
        int removed = jdbc.sql("DELETE FROM cart_item WHERE id = :id AND cart_id = :cart")
                .param("id", itemId).param("cart", cartId).update();
        if (removed == 0) {
            throw ApiException.notFound("Bag item");
        }
        touch(cartId);
        return view(cartId);
    }

    @Transactional
    public CartView dismissNotice(CartOwner owner) {
        Optional<Long> cartId = find(owner, true);
        cartId.ifPresent(this::touch);
        return view(cartId.orElse(null));
    }

    /**
     * Puts a coupon on the bag (one per order). Refused with {@code COUPON_REJECTED} and the reason when the
     * code is unknown, not usable by this customer now, or gives nothing on this bag. Replaces any other code.
     */
    @Transactional
    public CartView applyCoupon(CartOwner owner, String code) {
        long cartId = find(owner, true).orElseThrow(() -> CouponService.rejected("EMPTY_BAG"));
        long couponId = coupons.idForCode(code).orElseThrow(() -> CouponService.rejected("UNKNOWN"));
        CouponCheck check = coupons.check(couponId, customer(cartId));
        if (check.problem() != null) {
            throw CouponService.rejected(check.problem());
        }
        List<PriceCalculator.Line> lines = pricingLines(cartId);
        if (lines.isEmpty()) {
            throw CouponService.rejected("EMPTY_BAG");
        }
        Quote quote = pricing.quote(lines, check.rule(), Delivery.STANDARD, null, member(cartId), 0);
        if (quote.couponProblem() != null) {
            throw CouponService.rejected(quote.couponProblem().code(), quote.couponProblem().amount());
        }
        jdbc.sql("UPDATE cart SET coupon_id = :c WHERE id = :id").param("c", couponId).param("id", cartId).update();
        touch(cartId);
        return view(cartId);
    }

    @Transactional
    public CartView removeCoupon(CartOwner owner) {
        Optional<Long> cartId = find(owner, true);
        cartId.ifPresent(id -> jdbc.sql("UPDATE cart SET coupon_id = NULL WHERE id = :id").param("id", id).update());
        return view(cartId.orElse(null));
    }

    /** Delivery and tax for a destination province, before the customer reaches checkout. */
    @Transactional(readOnly = true)
    public EstimateView estimate(CartOwner owner, String province, Delivery delivery) {
        Long cartId = find(owner, false).orElse(null);
        List<PriceCalculator.Line> lines = cartId == null ? List.of() : pricingLines(cartId);
        CouponRule rule = cartId == null ? null : usableCoupon(cartId);
        Quote q = pricing.quote(lines, rule, delivery, province, cartId == null ? Member.GUEST : member(cartId),
                cartId == null ? 0 : rewardPoints(cartId));
        return new EstimateView(province, delivery.name(), q.subtotal(), q.discount(), q.shipping(), q.shippingDiscount(),
                q.taxes().stream().map(t -> new CartApi.TaxView(t.type(), t.rate(), t.amount())).toList(), q.tax(),
                q.total(), q.freeShippingRemaining(), promotion(q), q.couponDiscount(), q.reward().discount(),
                q.shippingPerk());
    }

    /** After an order is paid: removes the bought sizes from its bag (saved-for-later lines stay) and the code. */
    @Transactional
    public void removeOrdered(long cartId, List<Long> variantIds) {
        if (!variantIds.isEmpty()) {
            jdbc.sql("DELETE FROM cart_item WHERE cart_id = :c AND variant_id IN (:v) AND NOT saved_for_later")
                    .param("c", cartId).param("v", variantIds).update();
        }
        jdbc.sql("UPDATE cart SET coupon_id = NULL, reward_points = 0, updated_at = now() WHERE id = :c").param("c", cartId).update();
    }

    /**
     * Chooses how many points to spend on this bag (signed-in rewards members only): whole reward steps, at
     * most the balance. 0 spends none. The bag and checkout take only what the order allows (D79).
     */
    @Transactional
    public CartView setReward(CartOwner owner, int points) {
        if (owner.userId() == null) {
            throw new ApiException(ErrorCode.ACCESS_DENIED, "Sign in to use your points.");
        }
        Member member = rewards.member(owner.userId());
        if (member.level() == null) {
            throw new ApiException(ErrorCode.ACCESS_DENIED, "Points are for Block & Sole Rewards members.");
        }
        RewardsService.Program p = rewards.program();
        if (points < 0 || points % p.redeemPoints() != 0) {
            throw invalidPoints("Choose points in steps of " + p.redeemPoints() + ".");
        }
        if (points > member.balance()) {
            throw invalidPoints("You have " + member.balance() + " points.");
        }
        long cartId = find(owner, true).orElseThrow(() -> new ApiException(ErrorCode.CHECKOUT_CHANGED, "Your bag is empty."));
        jdbc.sql("UPDATE cart SET reward_points = :p WHERE id = :id").param("p", points).param("id", cartId).update();
        touch(cartId);
        return view(cartId);
    }

    private static ApiException invalidPoints(String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message,
                List.of(new com.blockandsole.shared.error.Problems.FieldErrorDto("points", "INVALID", message)));
    }

    private Member member(long cartId) {
        return rewards.member(customer(cartId).userId());
    }

    private int rewardPoints(long cartId) {
        return jdbc.sql("SELECT reward_points FROM cart WHERE id = :id").param("id", cartId).query(Integer.class).single();
    }

    /** A bag line ready to be ordered: pricing input plus the details copied onto the order. */
    public record CheckoutLine(PriceCalculator.Line pricing, long variantId, String sku, String productName,
                               String brandName, String colourway, String sizeLabel) {
    }

    /**
     * The bag as checkout needs it. {@code ready} is false when the bag is empty or a line needs attention;
     * {@code couponProblem} is set when the bag's code cannot be used now.
     */
    public record CheckoutBag(long cartId, Long userId, String guestHash, boolean ready, List<CheckoutLine> lines,
                              CouponRule coupon, String couponProblem, int rewardPoints) {
    }

    @Transactional(readOnly = true)
    public Optional<CheckoutBag> checkoutBag(CartOwner owner) {
        Optional<Long> cartId = find(owner, false);
        if (cartId.isEmpty()) {
            return Optional.empty();
        }
        long id = cartId.get();
        CartView view = view(id);
        Map<Long, PriceCalculator.Line> priced = new java.util.HashMap<>();
        pricingLines(id).forEach(l -> priced.put(l.key(), l));
        List<CheckoutLine> lines = jdbc.sql("""
                        SELECT ci.id, v.id AS variant_id, v.sku, v.size_label, c.name AS colourway, p.name, b.name AS brand
                        FROM cart_item ci JOIN product_variant v ON v.id = ci.variant_id
                        JOIN colourway c ON c.id = v.colourway_id JOIN product p ON p.id = c.product_id
                        JOIN brand b ON b.id = p.brand_id
                        WHERE ci.cart_id = :cart AND NOT ci.saved_for_later ORDER BY ci.created_at DESC, ci.id DESC
                        """)
                .param("cart", id)
                .query((rs, n) -> priced.containsKey(rs.getLong("id"))
                        ? new CheckoutLine(priced.get(rs.getLong("id")), rs.getLong("variant_id"), rs.getString("sku"),
                                rs.getString("name"), rs.getString("brand"), rs.getString("colourway"), rs.getString("size_label"))
                        : null)
                .list().stream().filter(java.util.Objects::nonNull).toList();
        CouponRule rule = null;
        String problem = null;
        if (view.coupon() != null) {
            Long couponId = jdbc.sql("SELECT coupon_id FROM cart WHERE id = :id").param("id", id).query(Long.class).single();
            CouponCheck check = coupons.check(couponId, customer(id));
            rule = check.rule();
            problem = check.problem() != null ? check.problem() : view.coupon().problem();
            if ("BETTER_OFFER".equals(problem)) {
                // A promotion saves more than this code: the order goes ahead with the promotion only.
                rule = null;
                problem = null;
            }
        }
        return Optional.of(new CheckoutBag(id, owner.userId(), owner.guestHash(), view.readyForCheckout(), lines, rule, problem,
                owner.userId() == null ? 0 : rewardPoints(id)));
    }

    @Transactional(readOnly = true)
    public boolean guestBagExists(String guestHash) {
        return find(CartOwner.guest(guestHash), false).isPresent();
    }

    /** A guest order this recent goes with its visitor when they sign in, so they can finish paying and see it (D148). */
    private static final Duration JUST_ORDERED = Duration.ofHours(1);

    /**
     * Combines a guest bag into the account's bag, then deletes the guest bag. Quantities of the same
     * size add up, capped at {@link #MAX_QUANTITY} and at the stock left (never below what either bag
     * had). Runs in its own transaction: a problem here must never stop the sign-in.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void merge(long userId, String guestHash) {
        Long guestId = jdbc.sql("SELECT id FROM cart WHERE guest_token_hash = :h FOR UPDATE")
                .param("h", guestHash).query(Long.class).optional().orElse(null);
        if (guestId == null) {
            return;
        }
        List<Line> guestLines = jdbc.sql("""
                        SELECT id, variant_id, quantity, saved_for_later FROM cart_item WHERE cart_id = :c
                        ORDER BY created_at, id
                        """)
                .param("c", guestId)
                .query((rs, n) -> new Line(rs.getLong("id"), rs.getLong("variant_id"), rs.getInt("quantity"),
                        rs.getBoolean("saved_for_later")))
                .list();
        adoptOrders(userId, guestId, guestHash);
        if (guestLines.isEmpty()) {
            jdbc.sql("DELETE FROM cart WHERE id = :id").param("id", guestId).update();
            return;
        }
        long userCart = findOrCreate(CartOwner.user(userId));
        boolean capped = false;
        for (Line g : guestLines) {
            Optional<Line> mine = lineForVariant(userCart, g.variantId());
            if (mine.isPresent()) {
                int total = mine.get().quantity() + g.quantity();
                int available = skuById(g.variantId(), null).available();
                int quantity = Math.min(Math.min(total, MAX_QUANTITY),
                        Math.max(available, Math.max(mine.get().quantity(), g.quantity())));
                capped |= quantity < total;
                jdbc.sql("""
                                UPDATE cart_item SET quantity = :q, saved_for_later = :saved, updated_at = now() WHERE id = :id
                                """)
                        .param("q", quantity).param("saved", mine.get().savedForLater() && g.savedForLater())
                        .param("id", mine.get().id()).update();
            } else if (lineCount(userCart) < MAX_LINES) {
                jdbc.sql("UPDATE cart_item SET cart_id = :to, updated_at = now() WHERE id = :id")
                        .param("to", userCart).param("id", g.id()).update();
            } else {
                capped = true;
            }
        }
        jdbc.sql("DELETE FROM cart WHERE id = :id").param("id", guestId).update();
        jdbc.sql("UPDATE cart SET notice = :notice, updated_at = now() WHERE id = :id")
                .param("notice", capped ? "MERGE_CAPPED" : null).param("id", userCart).update();
        log.info("Guest bag combined into the bag of account {} ({} line(s){})", userId, guestLines.size(),
                capped ? ", capped" : "");
    }

    /**
     * The order this visitor just placed as a guest follows them into the account: the confirmation page opens and,
     * once it is paid, its sizes leave the combined bag.
     */
    private void adoptOrders(long userId, long guestCart, String guestHash) {
        List<Long> adopted = jdbc.sql("""
                        UPDATE customer_order SET user_id = :u, cart_id = :cart, updated_at = now()
                        WHERE cart_id = :guest AND guest_token_hash = :h AND user_id IS NULL AND created_at > :since RETURNING id
                        """)
                .param("u", userId).param("cart", findOrCreate(CartOwner.user(userId))).param("guest", guestCart).param("h", guestHash)
                .param("since", Timestamp.from(clock.instant().minus(JUST_ORDERED))).query(Long.class).list();
        if (!adopted.isEmpty()) {
            jdbc.sql("UPDATE checkout_request SET owner_key = :key WHERE order_id IN (:ids)")
                    .param("key", "u:" + userId).param("ids", adopted).update();
            log.info("{} guest order(s) linked to account {} at sign-in", adopted.size(), userId);
        }
    }

    /** Deletes guest bags nobody opened for {@link #GUEST_CART_LIFETIME}. Account bags are kept. */
    @Transactional
    public int deleteStaleGuestCarts() {
        int deleted = jdbc.sql("DELETE FROM cart WHERE user_id IS NULL AND updated_at < :cutoff")
                .param("cutoff", Timestamp.from(clock.instant().minus(GUEST_CART_LIFETIME))).update();
        if (deleted > 0) {
            log.info("Deleted {} guest bag(s) unused for {} days", deleted, GUEST_CART_LIFETIME.toDays());
        }
        return deleted;
    }

    // --- reading ------------------------------------------------------------------------------

    /** Units of a line that this bag's own unpaid order holds: a new checkout replaces that order (D143). */
    private static final String IN_UNPAID_ORDER = """
            (SELECT COALESCE(SUM(sr.quantity), 0) FROM customer_order co
             JOIN stock_reservation sr ON sr.reference = co.order_number AND sr.status = 'ACTIVE' AND sr.variant_id = v.id
             WHERE co.cart_id = ci.cart_id AND co.status = 'AWAITING_PAYMENT')""";

    private CartView view(Long cartId) {
        if (cartId == null) {
            BigDecimal zero = BigDecimal.ZERO.setScale(2);
            return new CartView(List.of(), List.of(), 0, zero, zero, "CAD", false, null, MAX_QUANTITY, MAX_LINES,
                    null, zero, zero, zero, pricing.shippingRates().freeThreshold().setScale(2), zero, null, zero, null);
        }
        String notice = jdbc.sql("SELECT notice FROM cart WHERE id = :id").param("id", cartId)
                .query(String.class).optional().orElse(null);
        List<CartLine> lines = jdbc.sql("""
                        SELECT ci.id, ci.quantity, ci.saved_for_later, ci.price_seen,
                               v.sku, v.size_label, v.size_system, v.width, v.active AS variant_active,
                               c.style_code, c.name AS colourway_name, c.currency AS colour_currency,
                               p.slug, p.name, p.status, b.name AS brand_name,
                               cl.id AS listed_id, cl.price, cl.regular_price, cl.discount_percent,
                               COALESCE(va.available, 0) + %s + %s AS available, %s
                        FROM cart_item ci
                        JOIN product_variant v ON v.id = ci.variant_id
                        JOIN colourway c ON c.id = v.colourway_id
                        JOIN product p ON p.id = c.product_id
                        JOIN brand b ON b.id = p.brand_id
                        LEFT JOIN colourway_listing cl ON cl.id = c.id
                        LEFT JOIN product_image i ON i.id = cl.primary_image_id
                        LEFT JOIN variant_online_availability va ON va.variant_id = v.id
                        WHERE ci.cart_id = :cart
                        ORDER BY ci.created_at DESC, ci.id DESC
                        """.formatted(ReleaseService.heldUnitsSql("(SELECT ct.user_id FROM cart ct WHERE ct.id = ci.cart_id)", "v.id"),
                                IN_UNPAID_ORDER, ImageUrls.columns("i", "img")))
                .param("cart", cartId)
                .query((rs, n) -> line(rs))
                .list();
        lines = withReleaseStates(cartId, lines);
        List<CartLine> bag = new ArrayList<>();
        List<CartLine> saved = new ArrayList<>();
        int count = 0;
        BigDecimal subtotal = BigDecimal.ZERO.setScale(2);
        BigDecimal savings = BigDecimal.ZERO.setScale(2);
        boolean ready = true;
        for (CartLine l : lines) {
            if (l.savedForLater()) {
                saved.add(l);
                continue;
            }
            bag.add(l);
            count += l.quantity();
            ready &= "AVAILABLE".equals(l.state());
            if (l.lineTotal() != null) {
                subtotal = subtotal.add(l.lineTotal());
                savings = savings.add(l.regularPrice().subtract(l.unitPrice()).multiply(BigDecimal.valueOf(l.quantity())));
            }
        }
        Summary summary = summary(cartId);
        return new CartView(bag, saved, count, subtotal, savings, "CAD", ready && !bag.isEmpty(), notice,
                MAX_QUANTITY, MAX_LINES, summary.coupon(), summary.quote().discount(), summary.quote().shipping(),
                summary.quote().shippingDiscount(), summary.quote().freeShippingRemaining(),
                summary.quote().subtotal().subtract(summary.quote().discount()).add(summary.quote().shipping()),
                promotion(summary.quote()), summary.quote().couponDiscount(), summary.reward());
    }

    /**
     * Release lines that cannot be bought now say why (NOT_RELEASED, MEMBERS_ONLY, OVER_LIMIT) and keep the bag
     * from checkout; a cancelled release shows as unavailable (D81, D83).
     */
    private List<CartLine> withReleaseStates(long cartId, List<CartLine> lines) {
        record Row(long lineId, long colourwayId, long variantId, int quantity) {
        }
        List<Row> rows = jdbc.sql("""
                        SELECT ci.id, v.colourway_id, v.id AS variant_id, ci.quantity FROM cart_item ci
                        JOIN product_variant v ON v.id = ci.variant_id
                        JOIN product_release r ON r.colourway_id = v.colourway_id
                        WHERE ci.cart_id = :c AND NOT ci.saved_for_later
                        """)
                .param("c", cartId)
                .query((rs, n) -> new Row(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getInt(4)))
                .list();
        if (rows.isEmpty()) {
            return lines;
        }
        Map<Long, String> problems = releases.bagProblems(rows.stream()
                .map(r -> new ReleaseService.BagLine(r.colourwayId(), r.variantId(), r.quantity())).toList(), customer(cartId).userId());
        Map<Long, String> byLine = new java.util.HashMap<>();
        rows.forEach(r -> {
            if (problems.containsKey(r.colourwayId())) {
                byLine.put(r.lineId(), problems.get(r.colourwayId()));
            }
        });
        return lines.stream().map(l -> byLine.containsKey(l.id())
                && ("AVAILABLE".equals(l.state()) || "NOT_ENOUGH_STOCK".equals(l.state()))
                ? l.withState(byLine.get(l.id())) : l).toList();
    }

    /** Units in the bag (not saved for later) of one colourway, all sizes, leaving out some lines. */
    private int colourwayQuantity(long cartId, long colourwayId, long exceptLineId) {
        return colourwayQuantity(cartId, colourwayId, List.of(exceptLineId));
    }

    private int colourwayQuantity(long cartId, long colourwayId, List<Long> exceptLineIds) {
        return jdbc.sql("""
                        SELECT COALESCE(SUM(ci.quantity), 0) FROM cart_item ci
                        JOIN product_variant v ON v.id = ci.variant_id
                        WHERE ci.cart_id = :c AND v.colourway_id = :cw AND NOT ci.saved_for_later AND ci.id NOT IN (:except)
                        """)
                .param("c", cartId).param("cw", colourwayId).param("except", exceptLineIds)
                .query(Integer.class).single();
    }

    private static CartApi.PromotionView promotion(Quote q) {
        return q.promotion() == null ? null : new CartApi.PromotionView(q.promotion().name(), q.promotion().discount());
    }

    private record Summary(CouponView coupon, Quote quote, CartApi.RewardView reward) {
    }

    /** Coupon and standard delivery for the bag; tax waits for a destination. */
    private Summary summary(long cartId) {
        List<PriceCalculator.Line> lines = pricingLines(cartId);
        Long couponId = jdbc.sql("SELECT coupon_id FROM cart WHERE id = :id").param("id", cartId)
                .query(Long.class).optional().orElse(null);
        CouponCustomer customer = customer(cartId);
        Member member = rewards.member(customer.userId());
        int points = rewardPoints(cartId);
        if (couponId == null) {
            Quote quote = pricing.quote(lines, null, Delivery.STANDARD, null, member, points);
            return new Summary(null, quote, rewardView(member, points, quote));
        }
        CouponCheck check = coupons.check(couponId, customer);
        CouponRule rule = check.rule();
        if (check.problem() != null) {
            Quote quote = pricing.quote(lines, null, Delivery.STANDARD, null, member, points);
            return new Summary(new CouponView(rule.code(), rule.description(), check.problem(), null), quote,
                    rewardView(member, points, quote));
        }
        Quote quote = pricing.quote(lines, rule, Delivery.STANDARD, null, member, points);
        var problem = quote.couponProblem();
        return new Summary(new CouponView(rule.code(), rule.description(), problem == null ? null : problem.code(),
                problem == null ? null : problem.amount()), quote, rewardView(member, points, quote));
    }

    /** The points box of the bag, for rewards members; null for everyone else. */
    private CartApi.RewardView rewardView(Member member, int requested, Quote quote) {
        if (member.level() == null) {
            return null;
        }
        RewardsService.Program p = rewards.program();
        return new CartApi.RewardView(member.level().name(), member.balance(), requested, quote.reward().points(),
                quote.reward().discount(), quote.reward().maxPoints(), p.redeemPoints(), p.redeemValue(),
                quote.shippingPerk());
    }

    /** The bag's coupon when it can be used now, else null. */
    private CouponRule usableCoupon(long cartId) {
        Long couponId = jdbc.sql("SELECT coupon_id FROM cart WHERE id = :id").param("id", cartId)
                .query(Long.class).optional().orElse(null);
        if (couponId == null) {
            return null;
        }
        CouponCheck check = coupons.check(couponId, customer(cartId));
        return check.problem() == null ? check.rule() : null;
    }

    /** The account behind a bag, for members-only codes and per-customer limits; a guest has none yet. */
    private CouponCustomer customer(long cartId) {
        return jdbc.sql("SELECT c.user_id, u.email FROM cart c LEFT JOIN app_user u ON u.id = c.user_id WHERE c.id = :id")
                .param("id", cartId)
                .query((rs, n) -> new CouponCustomer((Long) rs.getObject("user_id"), rs.getString("email")))
                .single();
    }

    /** Bag lines that have a price now (the same ones the subtotal counts), ready for the pricing engine. */
    private List<PriceCalculator.Line> pricingLines(long cartId) {
        record Raw(long id, long productId, long brandId, String taxCategory, java.math.BigDecimal price, int quantity,
                   boolean release) {
        }
        List<Raw> raw = jdbc.sql("""
                        SELECT ci.id, p.id AS product_id, p.brand_id, p.tax_category, cl.price, ci.quantity,
                               EXISTS (SELECT 1 FROM product_release r WHERE r.colourway_id = c.id) AS release
                        FROM cart_item ci
                        JOIN product_variant v ON v.id = ci.variant_id
                        JOIN colourway c ON c.id = v.colourway_id
                        JOIN product p ON p.id = c.product_id
                        JOIN colourway_listing cl ON cl.id = c.id
                        LEFT JOIN variant_online_availability va ON va.variant_id = v.id
                        WHERE ci.cart_id = :cart AND NOT ci.saved_for_later AND p.status = 'ACTIVE' AND v.active
                          AND COALESCE(va.available, 0) + %s + %s > 0
                        ORDER BY ci.created_at DESC, ci.id DESC
                        """.formatted(ReleaseService.heldUnitsSql("(SELECT ct.user_id FROM cart ct WHERE ct.id = ci.cart_id)", "v.id"), IN_UNPAID_ORDER))
                .param("cart", cartId)
                .query((rs, n) -> new Raw(rs.getLong("id"), rs.getLong("product_id"), rs.getLong("brand_id"),
                        rs.getString("tax_category"), rs.getBigDecimal("price"), rs.getInt("quantity"),
                        rs.getBoolean("release")))
                .list();
        Map<Long, Set<Long>> categories = pricing.categoryIds(raw.stream().map(Raw::productId).distinct().toList());
        // A colourway with a release record is a release: offers leave it out unless they include releases (D37).
        return raw.stream().map(r -> new PriceCalculator.Line(r.id(), r.productId(), r.brandId(),
                categories.getOrDefault(r.productId(), Set.of()), r.taxCategory(), r.release(), r.price(), r.quantity()))
                .toList();
    }

    private CartLine line(ResultSet rs) throws SQLException {
        boolean listed = rs.getObject("listed_id") != null && "ACTIVE".equals(rs.getString("status"))
                && rs.getBoolean("variant_active");
        int quantity = rs.getInt("quantity");
        int available = Math.max(rs.getInt("available"), 0);
        String state;
        if (!listed) {
            state = "UNAVAILABLE";
        } else if (available == 0) {
            state = "SOLD_OUT";
        } else if (quantity > available) {
            state = "NOT_ENOUGH_STOCK";
        } else {
            state = "AVAILABLE";
        }
        boolean priced = listed && available > 0;
        BigDecimal price = listed ? rs.getBigDecimal("price") : null;
        Integer remaining = listed && available > 0 && available <= ProductDetailService.LOW_STOCK_THRESHOLD
                ? available : null;
        return new CartLine(rs.getLong("id"), rs.getString("sku"), rs.getString("size_label"),
                rs.getString("size_system"), rs.getString("width"), listed ? rs.getString("slug") : null,
                rs.getString("name"), rs.getString("brand_name"), rs.getString("colourway_name"),
                rs.getString("style_code"), listed ? images.read(rs, "img") : null, price,
                listed ? rs.getBigDecimal("regular_price") : null, listed ? rs.getInt("discount_percent") : 0,
                rs.getBigDecimal("price_seen"), priced ? price.multiply(BigDecimal.valueOf(quantity)) : null,
                quantity, listed ? Math.min(MAX_QUANTITY, Math.max(available, 1)) : quantity, remaining, state,
                rs.getBoolean("saved_for_later"));
    }

    // --- helpers -------------------------------------------------------------------------------

    private Optional<Long> find(CartOwner owner, boolean lock) {
        if (owner.isNone()) {
            return Optional.empty();
        }
        String where = owner.userId() != null ? "user_id = :key" : "guest_token_hash = :key";
        return jdbc.sql("SELECT id FROM cart WHERE " + where + (lock ? " FOR UPDATE" : ""))
                .param("key", owner.userId() != null ? owner.userId() : owner.guestHash())
                .query(Long.class).optional();
    }

    private long findOrCreate(CartOwner owner) {
        if (owner.isNone()) {
            throw new IllegalArgumentException("A bag needs an owner");
        }
        long id = owner.userId() != null
                ? jdbc.sql("""
                        INSERT INTO cart (user_id) VALUES (:key)
                        ON CONFLICT (user_id) DO UPDATE SET user_id = EXCLUDED.user_id RETURNING id
                        """).param("key", owner.userId()).query(Long.class).single()
                : jdbc.sql("""
                        INSERT INTO cart (guest_token_hash) VALUES (:key)
                        ON CONFLICT (guest_token_hash) DO UPDATE SET guest_token_hash = EXCLUDED.guest_token_hash RETURNING id
                        """).param("key", owner.guestHash()).query(Long.class).single();
        jdbc.sql("SELECT id FROM cart WHERE id = :id FOR UPDATE").param("id", id).query(Long.class).single();
        return id;
    }

    /** A size by SKU; {@code userId} adds back a pair that customer holds in a draw (D88). */
    private Sku sku(String sku, Long userId) {
        return skuWhere("v.sku = :key", sku, userId).orElseThrow(() -> ApiException.notFound("Product"));
    }

    private Sku skuById(long variantId, Long userId) {
        return skuWhere("v.id = :key", variantId, userId).orElseThrow();
    }

    private Optional<Sku> skuWhere(String where, Object key, Long userId) {
        return jdbc.sql("""
                        SELECT v.id, c.product_id, c.id AS colourway_id, p.status, cl.id IS NOT NULL AS listed, v.active AND c.active AS active,
                               cl.price, GREATEST(COALESCE(va.available, 0), 0) + %s AS available
                        FROM product_variant v
                        JOIN colourway c ON c.id = v.colourway_id
                        JOIN product p ON p.id = c.product_id
                        LEFT JOIN colourway_listing cl ON cl.id = c.id
                        LEFT JOIN variant_online_availability va ON va.variant_id = v.id
                        WHERE\s""".formatted(ReleaseService.heldUnitsSql("CAST(:uid AS BIGINT)", "v.id")) + where)
                .param("key", key).param("uid", userId, java.sql.Types.BIGINT)
                .query((rs, n) -> new Sku(rs.getLong("id"), rs.getLong("product_id"), rs.getLong("colourway_id"), rs.getString("status"),
                        rs.getBoolean("listed"), rs.getBoolean("active"), rs.getBigDecimal("price"),
                        rs.getInt("available")))
                .optional();
    }

    private Optional<Line> lineForVariant(long cartId, long variantId) {
        return jdbc.sql("SELECT id, variant_id, quantity, saved_for_later FROM cart_item WHERE cart_id = :c AND variant_id = :v")
                .param("c", cartId).param("v", variantId)
                .query((rs, n) -> new Line(rs.getLong("id"), rs.getLong("variant_id"), rs.getInt("quantity"),
                        rs.getBoolean("saved_for_later")))
                .optional();
    }

    private Line line(long cartId, long itemId) {
        return jdbc.sql("SELECT id, variant_id, quantity, saved_for_later FROM cart_item WHERE cart_id = :c AND id = :id")
                .param("c", cartId).param("id", itemId)
                .query((rs, n) -> new Line(rs.getLong("id"), rs.getLong("variant_id"), rs.getInt("quantity"),
                        rs.getBoolean("saved_for_later")))
                .optional()
                .orElseThrow(() -> ApiException.notFound("Bag item"));
    }

    private BigDecimal priceSeen(long lineId) {
        return jdbc.sql("SELECT price_seen FROM cart_item WHERE id = :id").param("id", lineId)
                .query(BigDecimal.class).single();
    }

    private void updateLine(long lineId, long variantId, int quantity, boolean saved, BigDecimal price) {
        jdbc.sql("""
                        UPDATE cart_item SET variant_id = :v, quantity = :q, saved_for_later = :saved, price_seen = :price,
                            updated_at = now() WHERE id = :id
                        """)
                .param("v", variantId).param("q", quantity).param("saved", saved).param("price", price)
                .param("id", lineId).update();
    }

    /** Refuses more than the per-size limit, and raising a quantity past the stock left. */
    private static void checkQuantity(int quantity, int before, int available) {
        if (quantity > MAX_QUANTITY) {
            throw new ApiException(ErrorCode.LIMIT_REACHED, "You can buy up to " + MAX_QUANTITY + " of each size.");
        }
        if (quantity > before && quantity > available) {
            throw new ApiException(ErrorCode.OUT_OF_STOCK, available == 0
                    ? "This size is sold out." : "Only " + available + " left in this size.");
        }
    }

    private void checkLineLimit(long cartId) {
        if (lineCount(cartId) >= MAX_LINES) {
            throw new ApiException(ErrorCode.LIMIT_REACHED,
                    "Your bag is full (" + MAX_LINES + " items). Remove something to add this.");
        }
    }

    private int lineCount(long cartId) {
        return jdbc.sql("SELECT count(*) FROM cart_item WHERE cart_id = :c").param("c", cartId)
                .query(Integer.class).single();
    }

    /** Marks the bag as used and clears a one-off notice: the customer has seen and changed the bag. */
    private void touch(long cartId) {
        jdbc.sql("UPDATE cart SET updated_at = now(), notice = NULL WHERE id = :id").param("id", cartId).update();
    }
}
