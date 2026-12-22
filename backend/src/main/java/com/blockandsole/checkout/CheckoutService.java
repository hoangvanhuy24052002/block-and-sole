package com.blockandsole.checkout;

import com.blockandsole.cart.CartService;
import com.blockandsole.cart.CartService.CartOwner;
import com.blockandsole.cart.CartService.CheckoutBag;
import com.blockandsole.cart.CartService.CheckoutLine;
import com.blockandsole.checkout.CheckoutApi.CheckoutRequest;
import com.blockandsole.checkout.CheckoutApi.QuoteRequest;
import com.blockandsole.checkout.CheckoutApi.OptionsView;
import com.blockandsole.checkout.CheckoutApi.QuoteView;
import com.blockandsole.checkout.CheckoutApi.StartView;
import com.blockandsole.checkout.CheckoutApi.Store;
import com.blockandsole.checkout.CheckoutApi.TaxLine;
import com.blockandsole.checkout.CheckoutApi.GiftCardView;
import com.blockandsole.customer.PostalCode;
import com.blockandsole.giftcard.GiftCardService;
import com.blockandsole.order.OrderApi.NewLine;
import com.blockandsole.order.OrderApi.NewOrder;
import com.blockandsole.order.OrderApi.NewTax;
import com.blockandsole.order.OrderApi.OrderView;
import com.blockandsole.order.OrderApi.Placed;
import com.blockandsole.order.OrderService;
import com.blockandsole.payment.PaymentProvider;
import com.blockandsole.payment.PaymentProviderException;
import com.blockandsole.payment.PaymentService;
import com.blockandsole.pricing.CouponService;
import com.blockandsole.pricing.PriceCalculator;
import com.blockandsole.pricing.PriceCalculator.CouponRule;
import com.blockandsole.pricing.PriceCalculator.Delivery;
import com.blockandsole.pricing.PriceCalculator.Quote;
import com.blockandsole.pricing.PricingService;
import com.blockandsole.rewards.RewardsService;
import com.blockandsole.rewards.RewardsService.Member;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Checkout (spec sections 9 and 11): quote, place the order (stock held, coupon claimed), start the
 * payment, and confirm it with a server-side check. Provider calls happen outside database transactions.
 */
@Service
public class CheckoutService {

    private static final Logger log = LoggerFactory.getLogger(CheckoutService.class);
    /** The smallest card payment Stripe accepts in CAD. */
    static final BigDecimal MIN_CARD_PAYMENT = new BigDecimal("0.50");
    private static final Map<String, String> POSTAL_FIRST_LETTERS = Map.ofEntries(
            Map.entry("NL", "A"), Map.entry("NS", "B"), Map.entry("PE", "C"), Map.entry("NB", "E"),
            Map.entry("QC", "GHJ"), Map.entry("ON", "KLMNP"), Map.entry("MB", "R"), Map.entry("SK", "S"),
            Map.entry("AB", "T"), Map.entry("BC", "V"), Map.entry("NT", "X"), Map.entry("NU", "X"), Map.entry("YT", "Y"));

    private final CartService carts;
    private final PricingService pricing;
    private final OrderService orders;
    private final PaymentService payments;
    private final PaymentProvider provider;
    private final JdbcClient jdbc;
    private final GiftCardService giftCards;
    private final RewardsService rewards;
    private final TransactionTemplate tx;

    private final com.blockandsole.campaign.SubscriptionService subscriptions;

    CheckoutService(CartService carts, PricingService pricing, OrderService orders, PaymentService payments,
                    PaymentProvider provider, JdbcClient jdbc, GiftCardService giftCards, RewardsService rewards,
                    com.blockandsole.campaign.SubscriptionService subscriptions, TransactionTemplate tx) {
        this.tx = tx;
        this.subscriptions = subscriptions;
        this.rewards = rewards;
        this.giftCards = giftCards;
        this.carts = carts;
        this.pricing = pricing;
        this.orders = orders;
        this.payments = payments;
        this.provider = provider;
        this.jdbc = jdbc;
    }

    public OptionsView options() {
        var rates = pricing.shippingRates();
        List<Store> stores = jdbc.sql("""
                        SELECT id, name, city, province FROM location
                        WHERE type = 'STORE' AND active AND offers_pickup AND province IS NOT NULL ORDER BY province, city, name
                        """)
                .query((rs, n) -> new Store(rs.getLong("id"), rs.getString("name"), rs.getString("city"),
                        rs.getString("province")))
                .list();
        return new OptionsView(provider.configured(), rates.standard(), rates.freeThreshold(), rates.express(), stores);
    }

    /** {@code coupon}: the bag's code, or null when it gives nothing because a promotion saves more. */
    private record Prepared(CheckoutBag bag, Quote quote, Delivery delivery, String taxProvince, String postalCode,
                            CouponRule coupon, GiftCardService.Card giftCard, BigDecimal giftApplied, BigDecimal amountDue) {
    }

    /**
     * How much of the total a gift card with this balance pays (after tax, D71). The card must pay at least
     * the provider's minimum when anything is left, so the gift card then pays a little less.
     */
    static BigDecimal giftApplied(BigDecimal total, BigDecimal balance) {
        BigDecimal applied = balance.min(total);
        BigDecimal due = total.subtract(applied);
        if (due.signum() > 0 && due.compareTo(MIN_CARD_PAYMENT) < 0) {
            applied = total.subtract(MIN_CARD_PAYMENT).max(BigDecimal.ZERO.setScale(2));
        }
        return applied;
    }

    /** Validates the request against the bag and prices it. Nothing is written. */
    private Prepared prepare(CartOwner owner, QuoteRequest r) {
        CheckoutBag bag = carts.checkoutBag(owner)
                .filter(b -> !b.lines().isEmpty())
                .orElseThrow(() -> new ApiException(ErrorCode.CHECKOUT_CHANGED, "Your bag is empty."));
        if (!bag.ready()) {
            throw new ApiException(ErrorCode.CHECKOUT_CHANGED, "Some items in your bag need your attention first.");
        }
        if (bag.couponProblem() != null) {
            throw CouponService.rejected(bag.couponProblem());
        }
        Delivery delivery = Delivery.valueOf(r.delivery());
        String taxProvince;
        String postal = null;
        if (delivery == Delivery.PICKUP) {
            if (r.storeId() == null) {
                throw field("storeId", "Choose a store for pickup.");
            }
            taxProvince = pricing.storeProvince(r.storeId());
        } else {
            var a = r.address();
            List<FieldErrorDto> errors = new ArrayList<>();
            if (a == null || blank(a.line1())) {
                errors.add(new FieldErrorDto("address.line1", "REQUIRED", "Enter the street address."));
            }
            if (a == null || blank(a.city())) {
                errors.add(new FieldErrorDto("address.city", "REQUIRED", "Enter the city."));
            }
            String province = a == null || a.province() == null ? "" : a.province().toUpperCase(Locale.ROOT);
            if (!PricingService.PROVINCES.contains(province)) {
                errors.add(new FieldErrorDto("address.province", "REQUIRED", "Choose a province or territory."));
            }
            postal = a == null ? null : PostalCode.normalise(a.postalCode()).orElse(null);
            if (postal == null) {
                errors.add(new FieldErrorDto("address.postalCode", "INVALID", "Enter a postal code like A1A 1A1."));
            } else if (POSTAL_FIRST_LETTERS.containsKey(province)
                    && POSTAL_FIRST_LETTERS.get(province).indexOf(postal.charAt(0)) < 0) {
                errors.add(new FieldErrorDto("address.postalCode", "MISMATCH", "This postal code isn't in the province chosen."));
            }
            if (!errors.isEmpty()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Check the delivery address.", errors);
            }
            taxProvince = province;
        }
        var pricingLines = bag.lines().stream().map(CheckoutLine::pricing).toList();
        Member member = rewards.member(bag.userId());
        CouponRule coupon = bag.coupon();
        Quote quote = pricing.quote(pricingLines, coupon, delivery, taxProvince, member, bag.rewardPoints());
        if (quote.couponProblem() != null && "BETTER_OFFER".equals(quote.couponProblem().code())) {
            // The promotion saves more with this delivery choice: the order goes ahead without the code.
            coupon = null;
            quote = pricing.quote(pricingLines, null, delivery, taxProvince, member, bag.rewardPoints());
        }
        if (quote.couponProblem() != null) {
            throw CouponService.rejected(quote.couponProblem().code(), quote.couponProblem().amount());
        }
        GiftCardService.Card card = null;
        BigDecimal applied = BigDecimal.ZERO.setScale(2);
        if (r.giftCardCode() != null && !r.giftCardCode().isBlank()) {
            card = giftCards.usable(r.giftCardCode(), "giftCardCode");
            applied = giftApplied(quote.total(), card.balance());
        }
        return new Prepared(bag, quote, delivery, taxProvince, postal, coupon, card, applied, quote.total().subtract(applied));
    }

    /**
     * The totals. An unpaid order of this customer would be replaced when they place a new one ({@link #start}),
     * so they are worked out as if it were already gone, in a transaction that is always undone (D143).
     */
    public QuoteView quote(CartOwner owner, QuoteRequest r) {
        String ownerKey = ownerKey(owner);
        if (ownerKey == null || orders.unpaid(ownerKey).isEmpty()) {
            return quoteNow(owner, r);
        }
        return tx.execute(s -> {
            s.setRollbackOnly();
            orders.unpaid(ownerKey).forEach(o -> orders.replace(o.id()));
            return quoteNow(owner, r);
        });
    }

    private QuoteView quoteNow(CartOwner owner, QuoteRequest r) {
        Prepared p = prepare(owner, r);
        Quote q = p.quote();
        return new QuoteView(q.subtotal(), q.discount(), p.coupon() == null ? null : p.coupon().code(),
                q.shipping(), q.shippingDiscount(),
                q.taxes().stream().map(t -> new TaxLine(t.type(), t.rate(), t.amount())).toList(), q.tax(), q.total(),
                p.taxProvince(), q.promotion() == null ? null : q.promotion().name(),
                q.promotion() == null ? null : q.promotion().discount(), q.couponDiscount(),
                p.giftCard() == null ? null : new GiftCardView(p.giftCard().last4(), p.giftCard().balance(), p.giftApplied()),
                p.amountDue(), q.reward().points(), q.reward().discount(), q.shippingPerk());
    }

    /**
     * Places the order and starts its payment. The same {@code Idempotency-Key} from the same bag always
     * returns the same order and payment, so a double-click creates one order and one charge. A new key means the
     * details or the bag changed: it replaces the customer's earlier unpaid order (D143).
     */
    public StartView start(CartOwner owner, String idempotencyKey, CheckoutRequest r) {
        String ownerKey = ownerKey(owner);
        if (ownerKey == null) {
            throw new ApiException(ErrorCode.CHECKOUT_CHANGED, "Your bag is empty.");
        }
        String detailsHash = GiftCardService.hash(r.toString());
        Optional<Placed> existing = orders.findByRequest(ownerKey, idempotencyKey, detailsHash);
        if (existing.isPresent()) {
            return resume(existing.get());
        }
        for (Placed earlier : orders.unpaid(ownerKey)) {
            // Paid a moment ago, before we heard of it: that order goes ahead instead of a second one.
            payments.checkWithProvider(earlier);
            if (!orders.replace(earlier.id())) {
                throw new ApiException(ErrorCode.CHECKOUT_CHANGED, "Your payment for order " + earlier.orderNumber()
                        + " went through, so that order is confirmed. We emailed you the details.");
            }
        }
        Prepared p = prepare(owner, new QuoteRequest(r.delivery(), r.address(), r.storeId(), r.giftCardCode()));
        Quote q = p.quote();
        if (p.amountDue().signum() > 0 && !provider.configured()) {
            throw new ApiException(ErrorCode.PAYMENTS_UNAVAILABLE, "Online payment isn't available right now.");
        }
        if (p.amountDue().signum() > 0 && p.amountDue().compareTo(MIN_CARD_PAYMENT) < 0) {
            throw new ApiException(ErrorCode.CHECKOUT_CHANGED, "Orders under $0.50 can't be paid by card.");
        }
        List<NewLine> lines = new ArrayList<>();
        List<CheckoutLine> bagLines = p.bag().lines();
        for (int i = 0; i < bagLines.size(); i++) {
            CheckoutLine l = bagLines.get(i);
            PriceCalculator.PricedLine priced = q.lines().get(i);
            lines.add(new NewLine(l.variantId(), l.sku(), l.productName(), l.brandName(), l.colourway(), l.sizeLabel(),
                    l.pricing().taxCategory(), l.pricing().unitPrice(), l.pricing().quantity(), priced.subtotal(),
                    priced.discount()));
        }
        var a = r.address();
        boolean pickup = p.delivery() == Delivery.PICKUP;
        NewOrder order = new NewOrder(ownerKey, idempotencyKey, owner.userId(), p.bag().cartId(), owner.guestHash(),
                r.email().trim(), r.firstName().trim(), r.lastName().trim(), blank(r.phone()) ? null : r.phone().trim(),
                p.delivery().name(), pickup ? null : a.line1().trim(), pickup || blank(a.line2()) ? null : a.line2().trim(),
                pickup ? null : a.city().trim(), pickup ? null : p.taxProvince(), pickup ? null : p.postalCode(),
                pickup ? r.storeId() : null, p.taxProvince(), q.subtotal(), q.discount(), q.shipping(), q.tax(), q.total(),
                p.coupon() == null ? null : p.coupon().id(),
                p.coupon() == null ? null : p.coupon().code(), lines,
                q.taxes().stream().map(t -> new NewTax(t.type(), t.rate(), t.amount())).toList(),
                q.promotion() == null ? null : q.promotion().id(), q.promotion() == null ? null : q.promotion().name(),
                q.promotion() == null ? java.math.BigDecimal.ZERO.setScale(2) : q.promotion().discount(),
                p.giftCard() == null ? null : p.giftCard().id(), p.giftApplied(), q.reward().points(), q.reward().discount(),
                detailsHash);
        Placed placed;
        try {
            placed = orders.place(order);
        } catch (DuplicateKeyException e) {
            // A simultaneous request with the same key won: return its order.
            placed = orders.findByRequest(ownerKey, idempotencyKey, detailsHash).orElseThrow(() -> e);
            return resume(placed);
        }
        if (Boolean.TRUE.equals(r.marketingOptIn())) {
            // The unticked box at checkout (D101): an account counts at once, a guest confirms by email.
            var topic = java.util.Set.of(com.blockandsole.campaign.MarketingApi.Topic.NEWS);
            if (owner.userId() != null) {
                subscriptions.optIn(owner.userId(), topic, com.blockandsole.campaign.MarketingApi.Source.CHECKOUT);
            } else {
                subscriptions.signUp(r.email(), com.blockandsole.campaign.MarketingApi.Topic.NEWS,
                        com.blockandsole.campaign.MarketingApi.Source.CHECKOUT);
            }
        }
        return resume(placed);
    }

    /** Starts (or picks up) the payment of an order still waiting for it. */
    private StartView resume(Placed order) {
        if (!"AWAITING_PAYMENT".equals(order.status())) {
            return new StartView(order.orderNumber(), null, provider.publishableKey(), order.total(), order.currency(),
                    order.expiresAt(), order.status(), order.amountDue());
        }
        if (!provider.configured()) {
            throw new ApiException(ErrorCode.PAYMENTS_UNAVAILABLE, "Online payment isn't available right now.");
        }
        try {
            String secret = payments.clientSecretFor(order);
            return new StartView(order.orderNumber(), secret, provider.publishableKey(), order.total(), order.currency(),
                    order.expiresAt(), order.status(), order.amountDue());
        } catch (PaymentProviderException e) {
            log.warn("Could not start payment for order {}: {}", order.orderNumber(), e.getMessage());
            throw new ApiException(ErrorCode.PAYMENTS_UNAVAILABLE,
                    "We couldn't reach our payment provider. Try again in a moment; your items are held for 15 minutes.");
        }
    }

    /** After the customer pays: asks the provider (server-side check) and returns the order. */
    public OrderView confirm(CartOwner owner, String orderNumber) {
        long id = orders.ownedOrderId(orderNumber, owner.userId(), owner.guestHash())
                .orElseThrow(() -> ApiException.notFound("Order"));
        payments.checkWithProvider(orders.placed(id));
        return orders.view(id);
    }

    /**
     * Another try at paying an order whose payment failed: the same order and provider payment, so nothing is held
     * or charged twice. Without a client secret when the order no longer waits for payment.
     */
    public StartView payAgain(CartOwner owner, String orderNumber) {
        long id = orders.ownedOrderId(orderNumber, owner.userId(), owner.guestHash())
                .orElseThrow(() -> ApiException.notFound("Order"));
        payments.checkWithProvider(orders.placed(id));
        return resume(orders.placed(id));
    }

    private static String ownerKey(CartOwner owner) {
        return owner.userId() != null ? "u:" + owner.userId() : owner.guestHash() != null ? "g:" + owner.guestHash() : null;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static ApiException field(String field, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message, List.of(new FieldErrorDto(field, "REQUIRED", message)));
    }
}
