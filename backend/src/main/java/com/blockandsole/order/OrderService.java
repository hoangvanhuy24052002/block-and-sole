package com.blockandsole.order;

import com.blockandsole.cart.CartService;
import com.blockandsole.giftcard.GiftCardService;
import com.blockandsole.inventory.StockService;
import com.blockandsole.notification.EmailContent;
import com.blockandsole.notification.MailSettings;
import com.blockandsole.notification.OutboxService;
import com.blockandsole.notification.InAppNotificationService;
import com.blockandsole.notification.InAppNotificationService.Topic;
import com.blockandsole.order.OrderApi.HistoryView;
import com.blockandsole.order.OrderApi.ItemView;
import com.blockandsole.order.OrderApi.NewLine;
import com.blockandsole.order.OrderApi.NewOrder;
import com.blockandsole.order.OrderApi.NewTax;
import com.blockandsole.order.OrderApi.OrderPage;
import com.blockandsole.order.OrderApi.OrderSummary;
import com.blockandsole.order.OrderApi.OrderView;
import com.blockandsole.order.OrderApi.Placed;
import com.blockandsole.order.OrderApi.TaxView;
import com.blockandsole.pricing.CouponService;
import com.blockandsole.rewards.RewardsService;
import com.blockandsole.pricing.CouponService.CouponCustomer;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.i18n.Lang;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shipping.ShipmentService;
import com.blockandsole.shipping.ShipmentService.ShipmentView;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Orders (spec section 11): placing one from a priced bag, and every later change of its order status
 * and payment status, each written to {@code order_status_history}. Never calls the payment provider:
 * provider work is queued in the outbox.
 * <ul>
 *   <li>Placing holds the stock (15 minutes) and claims the coupon use in the same transaction.</li>
 *   <li>Only {@link #markPaid}, driven by a verified webhook or a server-side check with the provider,
 *       confirms an order.</li>
 *   <li>Unpaid orders expire: stock and coupon use are given back and the payment is cancelled.</li>
 *   <li>A payment that arrives after expiry holds the stock again, or is refunded automatically.</li>
 * </ul>
 */
@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);
    private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final StockService stock;
    private final CouponService coupons;
    private final OutboxService outbox;
    private final InAppNotificationService notifications;
    private final MailSettings mail;
    private final CartService carts;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ShipmentService shipments;
    private final GiftCardService giftCards;
    private final RewardsService rewards;
    private final com.blockandsole.release.ReleaseService releases;
    private final com.blockandsole.release.DrawService draws;

    /** The customer may cancel until the order is packed (spec section 11). */
    static final Set<String> CANCELLABLE = Set.of("AWAITING_PAYMENT", "CONFIRMED", "PROCESSING");

    OrderService(JdbcClient jdbc, StockService stock, CouponService coupons, OutboxService outbox, MailSettings mail,
                 CartService carts, TransactionTemplate tx, Clock clock, ShipmentService shipments,
                 GiftCardService giftCards, RewardsService rewards, com.blockandsole.release.ReleaseService releases,
                 com.blockandsole.release.DrawService draws, InAppNotificationService notifications) {
        this.notifications = notifications;
        this.releases = releases;
        this.draws = draws;
        this.giftCards = giftCards;
        this.rewards = rewards;
        this.jdbc = jdbc;
        this.stock = stock;
        this.coupons = coupons;
        this.outbox = outbox;
        this.mail = mail;
        this.carts = carts;
        this.tx = tx;
        this.clock = clock;
        this.shipments = shipments;
    }

    /** What {@link #markPaid} did. */
    public enum PaidOutcome { CONFIRMED, ALREADY_PAID, LATE, UNKNOWN }

    // --- placing -------------------------------------------------------------------------------

    /** The order made with this key. A key used with other details is refused: that order has the old ones (D143). */
    @Transactional(readOnly = true)
    public Optional<Placed> findByRequest(String ownerKey, String idempotencyKey, String detailsHash) {
        record Request(long orderId, String detailsHash) {
        }
        return jdbc.sql("SELECT order_id, details_hash FROM checkout_request WHERE owner_key = :o AND idempotency_key = :k")
                .param("o", ownerKey).param("k", idempotencyKey)
                .query((rs, n) -> new Request(rs.getLong("order_id"), rs.getString("details_hash"))).optional()
                .map(r -> {
                    if (r.detailsHash() != null && !r.detailsHash().equals(detailsHash)) {
                        throw new ApiException(ErrorCode.CHECKOUT_CHANGED, "Your details changed. Continue to payment again.");
                    }
                    return placed(r.orderId());
                });
    }

    /** This customer's checkouts that still wait for payment. */
    @Transactional(readOnly = true)
    public List<Placed> unpaid(String ownerKey) {
        return jdbc.sql("""
                        SELECT o.id FROM checkout_request r JOIN customer_order o ON o.id = r.order_id
                        WHERE r.owner_key = :o AND o.status = 'AWAITING_PAYMENT' ORDER BY o.id
                        """)
                .param("o", ownerKey).query(Long.class).list().stream().distinct().map(this::placed).toList();
    }

    /**
     * Cancels an unpaid order because its customer starts checkout again, so it no longer holds their last pair,
     * coupon, points, gift card or release limit (D143). No email, and order lists leave it out. A payment that
     * still arrives for it is refunded. Returns false when the order was paid in the meantime: it stays.
     */
    @Transactional
    public boolean replace(long orderId) {
        OrderRow order = lock(orderId);
        if ("AWAITING_PAYMENT".equals(order.status())) {
            cancel(orderId, null, null, false);
            jdbc.sql("UPDATE customer_order SET replaced = TRUE WHERE id = :id").param("id", orderId).update();
            history(orderId, "ORDER", "CANCELLED", "CANCELLED", "Replaced: the customer started checkout again");
            return true;
        }
        return "CANCELLED".equals(order.status()) || "EXPIRED".equals(order.status());
    }

    /**
     * Creates the order, holds its stock and claims its coupon use, all or nothing. The idempotency row
     * is written first, so a second request with the same key fails fast on the primary key.
     */
    @Transactional
    public Placed place(NewOrder o) {
        String number = newNumber();
        Instant now = clock.instant();
        long id = jdbc.sql("""
                        INSERT INTO customer_order (order_number, user_id, cart_id, guest_token_hash, email, first_name,
                            last_name, phone, delivery_method, ship_line1, ship_line2, ship_city, ship_province,
                            ship_postal_code, pickup_location_id, tax_province, subtotal, discount, shipping, tax, total,
                            coupon_id, coupon_code, promotion_id, promotion_name, promotion_discount, gift_card_id,
                            gift_card_amount, reward_points, reward_discount, expires_at, locale, created_at, updated_at)
                        VALUES (:number, :user, :cart, :guest, :email, :first, :last, :phone, :delivery, :l1, :l2, :city,
                            :prov, :postal, :pickup, :taxProv, :subtotal, :discount, :shipping, :tax, :total, :coupon,
                            :code, :promotion, :promotionName, :promotionDiscount, :giftCard, :giftAmount, :rewardPoints,
                            :rewardDiscount, :expires, :locale, :now, :now)
                        RETURNING id
                        """)
                .param("number", number).param("user", o.userId()).param("cart", o.cartId())
                // Emails about this order follow the language it was placed in (D110).
                .param("locale", com.blockandsole.shared.i18n.Lang.ofRequest().code())
                .param("guest", o.guestTokenHash()).param("email", o.email()).param("first", o.firstName())
                .param("last", o.lastName()).param("phone", o.phone()).param("delivery", o.deliveryMethod())
                .param("l1", o.line1()).param("l2", o.line2()).param("city", o.city()).param("prov", o.province())
                .param("postal", o.postalCode()).param("pickup", o.pickupLocationId()).param("taxProv", o.taxProvince())
                .param("subtotal", o.subtotal()).param("discount", o.discount()).param("shipping", o.shipping())
                .param("tax", o.tax()).param("total", o.total()).param("coupon", o.couponId())
                .param("code", o.couponCode()).param("promotion", o.promotionId())
                .param("promotionName", o.promotionName()).param("promotionDiscount", o.promotionDiscount())
                .param("giftCard", o.giftCardId(), java.sql.Types.BIGINT).param("giftAmount", o.giftCardAmount())
                .param("rewardPoints", o.rewardPoints()).param("rewardDiscount", o.rewardDiscount())
                .param("expires", Timestamp.from(now.plus(StockService.RESERVATION_TTL)))
                .param("now", Timestamp.from(now))
                .query(Long.class).single();
        jdbc.sql("INSERT INTO checkout_request (owner_key, idempotency_key, order_id, details_hash) VALUES (:o, :k, :id, :h)")
                .param("h", o.detailsHash()).param("o", o.ownerKey()).param("k", o.idempotencyKey()).param("id", id).update();
        for (NewLine l : o.lines()) {
            jdbc.sql("""
                            INSERT INTO order_item (order_id, variant_id, sku, product_name, brand_name, colourway, size_label,
                                tax_category, unit_price, quantity, line_subtotal, discount, line_total)
                            VALUES (:id, :v, :sku, :name, :brand, :colour, :size, :taxCat, :price, :q, :sub, :disc, :total)
                            """)
                    .param("id", id).param("v", l.variantId()).param("sku", l.sku()).param("name", l.productName())
                    .param("brand", l.brandName()).param("colour", l.colourway()).param("size", l.sizeLabel())
                    .param("taxCat", l.taxCategory()).param("price", l.unitPrice()).param("q", l.quantity())
                    .param("sub", l.lineSubtotal()).param("disc", l.discount())
                    .param("total", l.lineSubtotal().subtract(l.discount())).update();
        }
        for (NewTax t : o.taxes()) {
            jdbc.sql("INSERT INTO order_tax (order_id, tax_type, rate, amount) VALUES (:id, :t, :r, :a)")
                    .param("id", id).param("t", t.type()).param("r", t.rate()).param("a", t.amount()).update();
        }
        history(id, "ORDER", null, "AWAITING_PAYMENT", "Order placed");
        history(id, "PAYMENT", null, "PENDING", null);
        // Release rules again, under a lock on each release: opening time, members only, purchase limit (D83).
        releases.claim(id, o.userId(), o.email(), com.blockandsole.release.ReleaseService.addressKey(o.line1(), o.postalCode()),
                o.lines().stream().map(l -> new com.blockandsole.release.ReleaseService.Bought(l.variantId(), l.quantity())).toList());
        hold(id, number, o.userId(), o.lines());
        if (o.couponId() != null) {
            coupons.claim(o.couponId(), new CouponCustomer(o.userId(), o.email()), number);
        }
        if (o.giftCardAmount().signum() > 0) {
            giftCards.redeem(o.giftCardId(), o.giftCardAmount(), id);
        }
        if (o.rewardPoints() > 0 && o.userId() != null) {
            // Locks the points account: a second checkout spending the same points fails here (D79).
            rewards.redeem(o.userId(), id, o.rewardPoints(), number);
        }
        log.info("Order {} placed ({} line(s), total {})", number, o.lines().size(), o.total());
        if (o.giftCardAmount().compareTo(o.total()) == 0) {
            // The gift card pays it all: no card payment, so the order is confirmed now (D71).
            OrderRow order = lock(id);
            stock.consume(number);
            draws.orderPaid(id);
            coupons.redeem(number);
            movePayment(order, "PAID", "Paid in full by gift card");
            moveOrder(order, "CONFIRMED", "Paid in full by gift card");
            confirmed(order);
        }
        return placed(id);
    }

    /**
     * Holds an order's stock: a draw winner's held pair moves into the order, and only the rest is reserved (D89).
     * In variant order, whatever the order in the bag, so two shoppers never wait for each other (D144).
     */
    private void hold(long orderId, String number, Long userId, List<NewLine> lines) {
        Map<Long, Integer> held = new java.util.HashMap<>(
                draws.takeHolds(orderId, number, userId,
                        lines.stream().map(NewLine::variantId).collect(java.util.stream.Collectors.toSet()),
                        clock.instant().plus(StockService.RESERVATION_TTL)));
        for (NewLine l : lines.stream().sorted(java.util.Comparator.comparingLong(NewLine::variantId)).toList()) {
            int fromHold = Math.min(l.quantity(), held.getOrDefault(l.variantId(), 0));
            held.merge(l.variantId(), -fromHold, Integer::sum);
            if (l.quantity() > fromHold) {
                stock.reserve(l.variantId(), l.quantity() - fromHold, number);
            }
        }
    }

    /** Remembers the provider payment started for an order. Safe to repeat. */
    @Transactional
    public void recordPayment(long orderId, String provider, String providerRef, BigDecimal amount, String currency) {
        jdbc.sql("""
                        INSERT INTO payment (order_id, provider, provider_ref, amount, currency)
                        VALUES (:o, :p, :ref, :a, :c) ON CONFLICT (provider_ref) DO NOTHING
                        """)
                .param("o", orderId).param("p", provider).param("ref", providerRef).param("a", amount)
                .param("c", currency).update();
    }

    @Transactional(readOnly = true)
    public Placed placed(long orderId) {
        return jdbc.sql("""
                        SELECT o.id, o.order_number, o.status, o.payment_status, o.total, o.currency, o.email, o.expires_at,
                               o.total - o.gift_card_amount AS amount_due,
                               (SELECT p.provider_ref FROM payment p WHERE p.order_id = o.id
                                ORDER BY p.status = 'SUCCEEDED' DESC, p.id DESC LIMIT 1) AS provider_ref
                        FROM customer_order o WHERE o.id = :id
                        """)
                .param("id", orderId)
                .query((rs, n) -> new Placed(rs.getLong("id"), rs.getString("order_number"), rs.getString("status"),
                        rs.getString("payment_status"), rs.getBigDecimal("total"), rs.getString("currency"),
                        rs.getString("email"), rs.getTimestamp("expires_at").toInstant(), rs.getString("provider_ref"),
                        rs.getBigDecimal("amount_due")))
                .single();
    }

    // --- payment results -------------------------------------------------------------------------

    /**
     * The provider says the payment succeeded (verified webhook or server-side check). Confirms an order
     * awaiting payment: the held stock is sold, the coupon use becomes final, the bag is emptied and the
     * confirmation email is queued. Repeats are harmless. A payment for an expired order returns LATE:
     * the caller then runs {@link #resolveLatePayment}.
     */
    @Transactional
    public PaidOutcome markPaid(String providerRef) {
        Optional<OrderRow> found = lockByPayment(providerRef);
        if (found.isEmpty()) {
            log.warn("Payment {} succeeded but matches no order", providerRef);
            return PaidOutcome.UNKNOWN;
        }
        OrderRow order = found.get();
        jdbc.sql("UPDATE payment SET status = 'SUCCEEDED', updated_at = now() WHERE provider_ref = :ref AND status IN ('PENDING', 'CANCELLED', 'FAILED')")
                .param("ref", providerRef).update();
        if ("PAID".equals(order.paymentStatus()) || "REFUNDED".equals(order.paymentStatus())) {
            return PaidOutcome.ALREADY_PAID;
        }
        if (!"AWAITING_PAYMENT".equals(order.status())) {
            movePayment(order, "PAID", "Payment arrived after the order expired");
            log.warn("Order {} was paid after it expired", order.number());
            return PaidOutcome.LATE;
        }
        int ordered = lines(order.id()).stream().mapToInt(NewLine::quantity).sum();
        // Locks the holds, so the expiry job cannot release one between this check and the sale (D144).
        if (stock.lockActiveUnits(order.number()) < ordered) {
            // Part of the 15-minute hold lapsed just before the payment arrived: settle it like a late payment.
            stock.release(order.number());
            draws.orderReleased(order.id());
            coupons.release(order.number());
            moveOrder(order, "EXPIRED", "Stock hold lapsed before payment arrived");
            movePayment(order, "PAID", "Payment arrived after the stock hold lapsed");
            return PaidOutcome.LATE;
        }
        stock.consume(order.number());
        draws.orderPaid(order.id());
        coupons.redeem(order.number());
        movePayment(order, "PAID", null);
        moveOrder(order, "CONFIRMED", "Payment received");
        confirmed(order);
        return PaidOutcome.CONFIRMED;
    }

    /** The customer's payment attempt failed. The order keeps waiting (they may try another card) until it expires. */
    @Transactional
    public void markPaymentFailed(String providerRef) {
        lockByPayment(providerRef).ifPresent(order -> {
            if ("PENDING".equals(order.paymentStatus())) {
                movePayment(order, "FAILED", "Payment attempt failed");
            }
        });
    }

    /** The provider is working on another try after a failed one: the order waits for its answer again. */
    @Transactional
    public void markPaymentProcessing(String providerRef) {
        lockByPayment(providerRef).ifPresent(order -> {
            if ("FAILED".equals(order.paymentStatus()) && "AWAITING_PAYMENT".equals(order.status())) {
                movePayment(order, "PENDING", "Another payment attempt is being processed");
            }
        });
    }

    /** Why a late payment could not be honoured: the order cannot have again what it had when it was placed. */
    private static final Set<ErrorCode> LATE_REFUND = Set.of(ErrorCode.OUT_OF_STOCK,
            ErrorCode.CHECKOUT_CHANGED, ErrorCode.COUPON_REJECTED, ErrorCode.PURCHASE_LIMIT, ErrorCode.RELEASE_CLOSED);

    private static String lateReason(ErrorCode code, Lang l) {
        return switch (code) {
            case OUT_OF_STOCK -> l.t("some of them have sold out since", "certains articles se sont épuisés depuis");
            case COUPON_REJECTED -> l.t("the code on it can't be used any more", "le code utilisé n’est plus valable");
            case PURCHASE_LIMIT -> l.t("with your newer order it would pass the limit of pairs per customer",
                    "avec votre commande plus récente, elle dépasserait la limite de paires par client");
            case RELEASE_CLOSED -> l.t("the release has been cancelled since", "le lancement a été annulé depuis");
            default -> l.t("the gift card balance or points on it have been used since",
                    "le solde de la carte-cadeau ou les points utilisés ont servi depuis");
        };
    }

    /**
     * A payment arrived for an expired order: take again everything expiry gave back (stock or the held draw
     * pair, coupon use, purchase limit, gift card, points) and confirm. If any of it is gone, cancel the order,
     * refund in full through the outbox and tell the customer (D144). Each branch is one transaction.
     */
    public void resolveLatePayment(long orderId) {
        Boolean settled = tx.execute(s -> {
            OrderRow order = lock(orderId);
            if (!"CANCELLED".equals(order.status()) || !"PAID".equals(order.paymentStatus())) {
                return false;
            }
            // The customer cancelled while the payment was on its way: give the money back.
            BigDecimal back = refundInFull(order, "Payment arrived after the order was cancelled: refunded in full");
            Lang l = order.lang();
            outbox.enqueueEmail(order.email(), new EmailContent(
                    l.t("Your order " + order.number() + " was refunded", "Votre commande " + order.number() + " a été remboursée"),
                    EmailContent.hi(l, order.firstName()),
                    List.of(l.t("Your payment for order " + order.number() + " arrived after the order was cancelled.",
                                    "Votre paiement pour la commande " + order.number() + " est arrivé après son annulation."),
                            l.t("We have refunded " + l.money(back) + " in full to your payment method. It can take 5 to 10 business days to appear.",
                                    "Nous avons remboursé " + l.money(back) + " en entier sur votre mode de paiement. "
                                    + "Le remboursement peut prendre de 5 à 10 jours ouvrables à paraître.")),
                    keepShopping(l), mail.link(l, "/"), questions(l), l));
            notifyOwner(order, l.t("Order " + order.number() + " refunded", "Commande " + order.number() + " remboursée"),
                    l.t("Your payment arrived after the order was cancelled, so we refunded " + l.money(back) + " in full.",
                            "Votre paiement est arrivé après l’annulation de la commande; nous avons donc remboursé " + l.money(back) + " en entier."));
            return true;
        });
        if (Boolean.TRUE.equals(settled)) {
            return;
        }
        try {
            tx.executeWithoutResult(s -> {
                OrderRow order = lock(orderId);
                if (!"EXPIRED".equals(order.status()) || !"PAID".equals(order.paymentStatus())) {
                    return;
                }
                Long userId = jdbc.sql("SELECT user_id FROM customer_order WHERE id = :id").param("id", orderId)
                        .query((rs, n) -> Optional.ofNullable((Long) rs.getObject("user_id"))).single().orElse(null);
                releases.claimAgain(orderId);
                hold(orderId, order.number(), userId, lines(orderId));
                coupons.claimAgain(order.number());
                GiftPart gift = giftPart(orderId);
                if (gift.amount().signum() > 0 && giftCards.heldFor(orderId).signum() == 0) {
                    // Expiry gave the gift card part back: take it again, or refund the card payment below.
                    giftCards.redeem(gift.cardId(), gift.amount(), orderId);
                }
                // Expiry gave the points back too: take them again (CHECKOUT_CHANGED when they are spent).
                rewards.redeemAgain(orderId);
                stock.consume(order.number());
                draws.orderPaid(orderId);
                coupons.redeem(order.number());
                moveOrder(order, "CONFIRMED", "Late payment: stock held again");
                confirmed(order);
            });
        } catch (ApiException e) {
            if (!LATE_REFUND.contains(e.code())) {
                throw e;
            }
            tx.executeWithoutResult(s -> {
                OrderRow order = lock(orderId);
                if (!"EXPIRED".equals(order.status())) {
                    return;
                }
                moveOrder(order, "CANCELLED", "Late payment: " + lateReason(e.code(), Lang.EN));
                BigDecimal back = refundInFull(order, "Refunded in full automatically");
                Lang l = order.lang();
                outbox.enqueueEmail(order.email(), new EmailContent(
                        l.t("Your order " + order.number() + " was refunded", "Votre commande " + order.number() + " a été remboursée"),
                        EmailContent.hi(l, order.firstName()),
                        List.of(l.t("Your payment for order " + order.number() + " reached us after the 15 minutes we hold items for, "
                                                + "and " + lateReason(e.code(), l) + ".",
                                        "Votre paiement pour la commande " + order.number() + " nous est parvenu après les 15 minutes "
                                                + "de réservation, et " + lateReason(e.code(), l) + "."),
                                l.t("We have cancelled the order and refunded " + l.money(back)
                                                + " in full to your payment method. It can take 5 to 10 business days to appear.",
                                        "Nous avons annulé la commande et remboursé " + l.money(back) + " en entier sur votre mode "
                                                + "de paiement. Le remboursement peut prendre de 5 à 10 jours ouvrables à paraître.")),
                        keepShopping(l), mail.link(l, "/"), questions(l), l));
                notifyOwner(order, l.t("Order " + order.number() + " refunded", "Commande " + order.number() + " remboursée"),
                        l.t("Your payment arrived late and " + lateReason(e.code(), l) + ", so we cancelled the order and refunded "
                                        + l.money(back) + ".",
                                "Votre paiement est arrivé en retard et " + lateReason(e.code(), l) + "; nous avons annulé la commande "
                                        + "et remboursé " + l.money(back) + "."));
            });
            log.info("Order {} refunded: paid after expiry, {}", orderId, e.code());
        }
    }

    /**
     * Expires unpaid orders that passed their 15 minutes, then settles any late payments. Returns how many expired.
     * One transaction per order: it never keeps one order's stock locked while it waits for another's (D144), and
     * an order that fails does not hold up the rest.
     */
    public int expireDue() {
        List<Long> due = jdbc.sql("""
                        SELECT id FROM customer_order WHERE status = 'AWAITING_PAYMENT' AND expires_at <= :now
                        ORDER BY expires_at LIMIT 50
                        """)
                .param("now", Timestamp.from(clock.instant())).query(Long.class).list();
        int expired = 0;
        for (long id : due) {
            try {
                expired += Boolean.TRUE.equals(tx.execute(s -> expire(id))) ? 1 : 0;
            } catch (RuntimeException e) {
                log.error("Order {} could not be expired; trying again next time: {}", id, com.blockandsole.shared.error.LogSafe.trace(e));
            }
        }
        // CANCELLED and still PAID: the refund of a payment that came after the cancel failed halfway.
        // In random order, so orders that keep failing can never fill every run.
        List<Long> late = jdbc.sql("SELECT id FROM customer_order WHERE status IN ('EXPIRED', 'CANCELLED') AND payment_status = 'PAID' ORDER BY random() LIMIT 20")
                .query(Long.class).list();
        for (long id : late) {
            try {
                resolveLatePayment(id);
            } catch (RuntimeException e) {
                log.error("Late payment of order {} could not be settled; trying again next time: {}", id, com.blockandsole.shared.error.LogSafe.trace(e));
            }
        }
        if (expired > 0) {
            log.info("Expired {} unpaid order(s)", expired);
        }
        return expired;
    }

    /** False when the order was paid, cancelled or taken by another instance since it was listed. */
    private boolean expire(long id) {
        boolean waiting = jdbc.sql("""
                        SELECT id FROM customer_order WHERE id = :id AND status = 'AWAITING_PAYMENT' AND expires_at <= :now
                        FOR UPDATE SKIP LOCKED
                        """)
                .param("id", id).param("now", Timestamp.from(clock.instant())).query(Long.class).optional().isPresent();
        if (!waiting) {
            return false;
        }
        OrderRow order = lock(id);
        moveOrder(order, "EXPIRED", "Not paid within 15 minutes");
        stock.release(order.number());
        draws.orderReleased(id);
        coupons.release(order.number());
        giftCards.release(id, "Order " + order.number() + " expired unpaid");
        rewards.release(id, "Given back: order " + order.number() + " expired unpaid");
        jdbc.sql("""
                        UPDATE payment SET status = 'CANCELLED', updated_at = now()
                        WHERE order_id = :id AND status = 'PENDING' RETURNING provider_ref
                        """).param("id", id).query(String.class).list()
                .forEach(ref -> outbox.enqueueTask("PAYMENT_CANCEL", ref, order.number()));
        return true;
    }

    /** Provider confirmed a refund. */
    @Transactional
    public void refundCompleted(String providerRef) {
        jdbc.sql("UPDATE payment SET status = 'REFUNDED', updated_at = now() WHERE provider_ref = :ref AND status = 'REFUND_PENDING'")
                .param("ref", providerRef).update();
        jdbc.sql("""
                        UPDATE refund SET status = 'SUCCEEDED', completed_at = :now
                        WHERE payment_ref = :ref AND reason = 'CANCELLED' AND status = 'PENDING'
                        """)
                .param("ref", providerRef).param("now", Timestamp.from(clock.instant())).update();
    }

    /**
     * The customer cancels before the order is packed. Unpaid: the stock hold and coupon use are given back
     * and the payment is cancelled. Paid: the units go back in stock and the payment is refunded in full
     * through the outbox. Either way the customer gets an email.
     */
    @Transactional
    public void cancel(long orderId, Long userId) {
        cancel(orderId, userId, null);
    }

    /**
     * As {@link #cancel(long, Long)}; {@code staffReason} set means staff cancelled it (Phase 9): the
     * history and the customer's email give the reason instead of "as you asked".
     */
    @Transactional
    public void cancel(long orderId, Long userId, String staffReason) {
        if (exchangeReturn(orderId).isPresent()) {
            throw new ApiException(ErrorCode.ORDER_NOT_CANCELLABLE,
                    "This order replaces an exchanged pair. Handle it from its return instead.");
        }
        cancel(orderId, userId, staffReason, true);
    }

    private void cancel(long orderId, Long userId, String staffReason, boolean notify) {
        OrderRow order = lock(orderId);
        if (!CANCELLABLE.contains(order.status())) {
            throw new ApiException(ErrorCode.ORDER_NOT_CANCELLABLE, "CANCELLED".equals(order.status())
                    ? "This order is already cancelled." : "This order can no longer be cancelled: it has been packed.");
        }
        boolean paid = "PAID".equals(order.paymentStatus()) || "PARTIALLY_REFUNDED".equals(order.paymentStatus());
        BigDecimal back = remaining(order.id());
        if ("AWAITING_PAYMENT".equals(order.status())) {
            stock.release(order.number());
            draws.orderReleased(order.id());
            coupons.release(order.number());
            giftCards.release(order.id(), "Order " + order.number() + " cancelled before payment");
            rewards.release(order.id(), "Given back: order " + order.number() + " cancelled");
            jdbc.sql("""
                            UPDATE payment SET status = 'CANCELLED', updated_at = now()
                            WHERE order_id = :id AND status = 'PENDING' RETURNING provider_ref
                            """).param("id", orderId).query(String.class).list()
                    .forEach(ref -> outbox.enqueueTask("PAYMENT_CANCEL", ref, order.number()));
        } else {
            stock.restockSold(order.number());
            if (paid) {
                refundInFull(order, "Refunded in full: order cancelled");
            }
        }
        moveOrder(order, "CANCELLED", staffReason == null ? "Cancelled by the customer" : "Cancelled by staff: " + staffReason, userId);
        jdbc.sql("UPDATE customer_order SET cancelled_at = :now, held_for_return = FALSE WHERE id = :id")
                .param("now", Timestamp.from(clock.instant())).param("id", orderId).update();
        if (!notify) {
            log.debug("Order {} cancelled without an email", order.number());
            return;
        }
        Lang l = order.lang();
        List<String> paragraphs = new ArrayList<>();
        paragraphs.add(staffReason == null
                ? l.t("Order " + order.number() + " is cancelled, as you asked.",
                        "La commande " + order.number() + " est annulée, comme demandé.")
                : l.t("We're sorry: we had to cancel order " + order.number() + ". Reason: " + staffReason,
                        "Nous sommes désolés : nous avons dû annuler la commande " + order.number() + ". Motif : " + staffReason));
        paragraphs.add("REFUNDED".equals(order.paymentStatus())
                ? l.t("Your payment was already refunded, so there is nothing more to give back.",
                        "Votre paiement a déjà été remboursé; il n’y a donc rien d’autre à rembourser.")
                : paid && back.signum() > 0
                ? l.t("We have refunded " + l.money(back) + refundDestination(l, order.id())
                                + ". Card refunds can take 5 to 10 business days to appear.",
                        "Nous avons remboursé " + l.money(back) + refundDestination(l, order.id())
                                + ". Les remboursements sur carte peuvent prendre de 5 à 10 jours ouvrables à paraître.")
                : l.t("Nothing was charged.", "Rien n’a été facturé."));
        outbox.enqueueEmail(order.email(), new EmailContent(
                l.t("Order " + order.number() + " cancelled", "Commande " + order.number() + " annulée"),
                EmailContent.hi(l, order.firstName()), paragraphs, keepShopping(l), mail.link(l, "/"), questions(l), l));
        notifyOwner(order, l.t("Order " + order.number() + " cancelled", "Commande " + order.number() + " annulée"), paragraphs.get(0));
        log.info("Order {} cancelled by {}", order.number(), staffReason == null ? "the customer" : "staff");
    }

    /**
     * Refunds everything still held: the gift card part straight back to the card, the card part through the
     * provider (outbox), recorded as one refund row (reason CANCELLED) so reports can date it. The order is
     * then refunded.
     */
    private BigDecimal refundInFull(OrderRow order, String note) {
        BigDecimal giftBack = giftCards.heldFor(order.id());
        Optional<String> ref = jdbc.sql("SELECT provider_ref FROM payment WHERE order_id = :id AND status = 'SUCCEEDED'")
                .param("id", order.id()).query(String.class).optional();
        BigDecimal cardBack = ref.isEmpty() ? BigDecimal.ZERO.setScale(2) : cardLeft(order.id());
        BigDecimal amount = giftBack.add(cardBack);
        long refundId = 0;
        if (amount.signum() > 0) {
            refundId = jdbc.sql("""
                            INSERT INTO refund (order_id, payment_ref, amount, gift_card_amount, reason, note, status, completed_at)
                            VALUES (:o, :ref, :amount, :gift, 'CANCELLED', :note, :status, :completed) RETURNING id
                            """)
                    .param("o", order.id()).param("ref", cardBack.signum() > 0 ? ref.get() : null)
                    .param("amount", amount).param("gift", giftBack).param("note", note)
                    .param("status", cardBack.signum() > 0 ? "PENDING" : "SUCCEEDED")
                    .param("completed", cardBack.signum() > 0 ? null : Timestamp.from(clock.instant()), java.sql.Types.TIMESTAMP)
                    .query(Long.class).single();
            jdbc.sql("UPDATE customer_order SET refunded_total = refunded_total + :a WHERE id = :id")
                    .param("a", amount).param("id", order.id()).update();
        }
        if (giftBack.signum() > 0) {
            giftCards.refund(order.id(), giftBack, "Refund: " + note, null);
        }
        if (cardBack.signum() > 0) {
            jdbc.sql("UPDATE payment SET status = 'REFUND_PENDING', updated_at = now() WHERE provider_ref = :ref")
                    .param("ref", ref.get()).update();
            // An earlier partial refund may still wait in the outbox. "Everything left" could overtake it and take its
            // money, so then this refund names its own amount (D148).
            boolean first = jdbc.sql("SELECT count(*) FROM refund WHERE payment_ref = :ref AND id <> :id")
                    .param("ref", ref.get()).param("id", refundId).query(Integer.class).single() == 0;
            if (first) {
                outbox.enqueueTask("PAYMENT_REFUND", ref.get(), order.number());
            } else {
                outbox.enqueueTask("REFUND", Long.toString(refundId), order.number());
            }
        }
        movePayment(order, "REFUNDED", note);
        rewards.refunded(order.id());
        return amount;
    }

    /** The order's gift card and what it was to pay (0 when none). */
    record GiftPart(Long cardId, BigDecimal amount) {
    }

    GiftPart giftPart(long orderId) {
        return jdbc.sql("SELECT gift_card_id, gift_card_amount FROM customer_order WHERE id = :id").param("id", orderId)
                .query((rs, n) -> new GiftPart((Long) rs.getObject("gift_card_id"), rs.getBigDecimal("gift_card_amount")))
                .single();
    }

    /** What the card paid and has not had back: card part minus the card share of every refund. */
    BigDecimal cardLeft(long orderId) {
        return jdbc.sql("""
                        SELECT o.total - o.gift_card_amount
                               - COALESCE((SELECT sum(r.amount - r.gift_card_amount) FROM refund r WHERE r.order_id = o.id), 0)
                        FROM customer_order o WHERE o.id = :id
                        """)
                .param("id", orderId).query(BigDecimal.class).single();
    }

    /** " to your gift card ending 1234", " to your payment method" or both, for refund emails. */
    String refundDestination(Lang l, long orderId) {
        GiftPart gift = giftPart(orderId);
        if (gift.cardId() == null) {
            return l.t(" to your payment method", " sur votre mode de paiement");
        }
        String last4 = giftCards.currentLast4(gift.cardId()).orElse("");
        String card = l.t("your gift card ending " + last4, "votre carte-cadeau se terminant par " + last4);
        return gift.amount().compareTo(total(orderId)) == 0
                ? l.t(" to ", " sur ") + card
                : l.t(" to your payment method and ", " sur votre mode de paiement et ") + card;
    }

    private BigDecimal total(long orderId) {
        return jdbc.sql("SELECT total FROM customer_order WHERE id = :id").param("id", orderId).query(BigDecimal.class).single();
    }

    // --- refunds, single items and exchanges (Phase 11) -------------------------------------------

    /** A refund just recorded: the card part goes to the provider through the outbox, the gift card part is back. */
    public record RefundDone(long refundId, BigDecimal amount, BigDecimal cardPart, BigDecimal giftPart, boolean full) {
    }

    static final Map<String, String> REFUND_REASONS = Map.of("PRICE_ADJUSTMENT", "price adjustment",
            "DAMAGED", "damaged item", "LATE_DELIVERY", "late delivery", "MISSING_ITEM", "missing item",
            "GOODWILL", "goodwill", "OTHER", "other", "CANCELLED", "order cancelled", "RETURN", "returned items",
            "ITEM_CANCELLED", "cancelled items");

    /**
     * Records a refund of {@code amount} on a locked, paid order: card first, then the gift card (D71). Never
     * more than what is left. {@code lines}: the units it is for and what each line gets (D143). Writes the
     * payment status change and queues the provider task; no email.
     */
    RefundDone issueRefund(OrderRow o, BigDecimal amount, String reason, String note, Map<Long, RefundMath.Part> lines,
                           Long userId) {
        if (!Set.of("PAID", "PARTIALLY_REFUNDED").contains(o.paymentStatus())) {
            throw new ApiException(ErrorCode.ORDER_STATE, "PENDING".equals(o.paymentStatus()) || "FAILED".equals(o.paymentStatus())
                    ? "This order hasn't been paid, so there is nothing to refund." : "This order is already refunded in full.");
        }
        Optional<String> paymentRef = jdbc.sql("SELECT provider_ref FROM payment WHERE order_id = :o AND status = 'SUCCEEDED'")
                .param("o", o.id()).query(String.class).optional();
        BigDecimal left = remaining(o.id());
        if (amount.compareTo(left) > 0) {
            throw OrderAdminService.invalid("amount", "At most " + money(left) + " is left to refund.");
        }
        BigDecimal cardLeft = paymentRef.isPresent() ? cardLeft(o.id()) : BigDecimal.ZERO.setScale(2);
        BigDecimal cardPart = amount.min(cardLeft);
        BigDecimal giftPart = amount.subtract(cardPart);
        if (giftPart.compareTo(giftCards.heldFor(o.id())) > 0) {
            throw new ApiException(ErrorCode.ORDER_STATE, "The payment for this order is being refunded already.");
        }
        boolean toCard = cardPart.signum() > 0;
        long refundId = jdbc.sql("""
                        INSERT INTO refund (order_id, payment_ref, amount, gift_card_amount, reason, note, created_by, status,
                            completed_at)
                        VALUES (:o, :ref, :amount, :gift, :reason, :note, :by, :status, :completed) RETURNING id
                        """)
                .param("o", o.id()).param("ref", toCard ? paymentRef.get() : null).param("amount", amount)
                .param("gift", giftPart).param("reason", reason)
                .param("note", note).param("by", userId, java.sql.Types.BIGINT).param("status", toCard ? "PENDING" : "SUCCEEDED")
                .param("completed", toCard ? null : Timestamp.from(clock.instant()), java.sql.Types.TIMESTAMP)
                .query(Long.class).single();
        if (giftPart.signum() > 0) {
            giftCards.refund(o.id(), giftPart, "Refund on " + o.number() + " (" + REFUND_REASONS.get(reason) + ")", userId);
        }
        lines.forEach((itemId, part) -> jdbc.sql("INSERT INTO refund_item (refund_id, order_item_id, quantity, amount) VALUES (:r, :i, :q, :a)")
                .param("r", refundId).param("i", itemId).param("q", part.quantity()).param("a", part.amount()).update());
        jdbc.sql("UPDATE customer_order SET refunded_total = refunded_total + :a, version = version + 1, updated_at = now() WHERE id = :o")
                .param("a", amount).param("o", o.id()).update();
        boolean full = amount.compareTo(left) == 0;
        String text = "Refund of " + money(amount) + " (" + REFUND_REASONS.get(reason) + ")";
        if (full || "PAID".equals(o.paymentStatus())) {
            movePayment(o, full ? "REFUNDED" : "PARTIALLY_REFUNDED", text, userId);
        } else {
            history(o.id(), "PAYMENT", o.paymentStatus(), o.paymentStatus(), text, userId);
        }
        if (toCard) {
            outbox.enqueueTask("REFUND", Long.toString(refundId), o.number());
        }
        rewards.refunded(o.id());
        log.info("Order {}: refund {} of {} recorded", o.number(), refundId, amount);
        return new RefundDone(refundId, amount, cardPart, giftPart, full);
    }

    /**
     * Refunds returned items (Phase 11) on the caller's transaction: locks the order, records the refund with
     * reason RETURN and the units it covers. The caller sends the customer's email.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public RefundDone refundReturn(long orderId, BigDecimal amount, Map<Long, RefundMath.Part> lines, String note, long userId) {
        return issueRefund(lock(orderId), amount, "RETURN", note, lines, userId);
    }

    /** Refunds of the order's lines, oldest first, for {@link RefundMath#left}; {@code before}: only older ones than this refund. */
    @Transactional(readOnly = true)
    public List<RefundMath.Past> pastRefunds(long orderId, Long before) {
        return jdbc.sql("""
                        SELECT ri.order_item_id, ri.quantity, ri.amount, r.reason IN ('ITEM_CANCELLED', 'RETURN') AS gone
                        FROM refund_item ri JOIN refund r ON r.id = ri.refund_id
                        WHERE r.order_id = :o AND (CAST(:before AS BIGINT) IS NULL OR r.id < :before) ORDER BY r.id
                        """)
                .param("o", orderId).param("before", before, java.sql.Types.BIGINT)
                .query((rs, n) -> new RefundMath.Past(rs.getLong("order_item_id"), rs.getInt("quantity"),
                        rs.getBigDecimal("amount"), rs.getBoolean("gone")))
                .list();
    }

    /** What is left to refund on the order (total minus every refund so far). */
    @Transactional(readOnly = true)
    public BigDecimal refundable(long orderId) {
        return remaining(orderId);
    }

    /** ": $x to your card and $y to your gift card ending 1234", or " to your original payment method", for emails. */
    @Transactional(readOnly = true)
    public String refundDestination(Lang l, long orderId, BigDecimal cardPart, BigDecimal giftPart) {
        if (giftPart.signum() == 0) {
            return l.t(" to your original payment method", " sur votre mode de paiement d’origine");
        }
        Long cardId = giftPart(orderId).cardId();
        String last4 = cardId == null ? "" : giftCards.currentLast4(cardId).orElse("");
        String gift = l.t("your gift card ending " + last4, "votre carte-cadeau se terminant par " + last4);
        return cardPart.signum() == 0
                ? l.t(" to ", " sur ") + gift
                : l.t(": " + l.money(cardPart) + " to your card and " + l.money(giftPart) + " to " + gift,
                        " : " + l.money(cardPart) + " sur votre carte et " + l.money(giftPart) + " sur " + gift);
    }

    /** The language an order's emails use (D110). */
    public Lang orderLang(long orderId) {
        return jdbc.sql("SELECT locale FROM customer_order WHERE id = :o").param("o", orderId).query(String.class)
                .optional().map(Lang::of).orElse(Lang.EN);
    }

    static String keepShopping(Lang l) {
        return l.t("Keep shopping", "Continuer à magasiner");
    }

    static String viewOrder(Lang l) {
        return l.t("View your order", "Voir votre commande");
    }

    static String questions(Lang l) {
        return l.t("Questions? Just reply to this email.", "Des questions? Répondez simplement à ce courriel.");
    }

    /** The order as it was charged, for {@link RefundMath}: lines, delivery and each tax with its exemptions. */
    @Transactional(readOnly = true)
    public RefundMath.Order charged(long orderId) {
        List<RefundMath.Line> lines = jdbc.sql("SELECT id, quantity, line_total, tax_category FROM order_item WHERE order_id = :o ORDER BY id")
                .param("o", orderId)
                .query((rs, n) -> new RefundMath.Line(rs.getLong("id"), rs.getInt("quantity"), rs.getBigDecimal("line_total"),
                        rs.getString("tax_category")))
                .list();
        Map<String, Set<String>> exempt = new HashMap<>();
        jdbc.sql("""
                        SELECT e.tax_type, e.tax_category FROM tax_exemption e JOIN customer_order o ON o.id = :o
                        WHERE e.province = o.tax_province
                          AND e.effective_from <= (o.created_at AT TIME ZONE 'America/Toronto')::DATE
                          AND (e.effective_to IS NULL OR e.effective_to > (o.created_at AT TIME ZONE 'America/Toronto')::DATE)
                        """)
                .param("o", orderId)
                .query((rs, n) -> exempt.computeIfAbsent(rs.getString("tax_type"), k -> new HashSet<>()).add(rs.getString("tax_category")))
                .list();
        List<RefundMath.Tax> taxes = jdbc.sql("SELECT tax_type, amount FROM order_tax WHERE order_id = :o")
                .param("o", orderId)
                .query((rs, n) -> new RefundMath.Tax(rs.getString("tax_type"), rs.getBigDecimal("amount"),
                        Set.copyOf(exempt.getOrDefault(rs.getString("tax_type"), Set.of()))))
                .list();
        BigDecimal shipping = jdbc.sql("SELECT shipping FROM customer_order WHERE id = :o").param("o", orderId)
                .query(BigDecimal.class).single();
        return new RefundMath.Order(lines, shipping, taxes);
    }

    /**
     * Staff cancel single units before the order is packed (D41 follow-up): the units go back in stock and
     * what was paid for them is refunded (reason ITEM_CANCELLED). Cancelling every unit left cancels the order.
     * The customer gets an email. Returns the amount refunded.
     */
    @Transactional
    public BigDecimal cancelItems(long orderId, Map<Long, Integer> units, String reason, long userId) {
        if (exchangeReturn(orderId).isPresent()) {
            throw new ApiException(ErrorCode.ORDER_NOT_CANCELLABLE,
                    "This order replaces an exchanged pair. Handle it from its return instead.");
        }
        return cancelUnits(orderId, units, reason, userId, true);
    }

    private BigDecimal cancelUnits(long orderId, Map<Long, Integer> units, String reason, Long userId, boolean notify) {
        OrderRow order = lock(orderId);
        if (!Set.of("CONFIRMED", "PROCESSING").contains(order.status())) {
            throw new ApiException(ErrorCode.ORDER_NOT_CANCELLABLE, "AWAITING_PAYMENT".equals(order.status())
                    ? "This order isn't paid yet: cancel the whole order instead."
                    : "Items can only be cancelled before the order is packed.");
        }
        record Open(long variantId, int open, int cancelled, String label) {
        }
        Map<Long, Open> open = new HashMap<>();
        jdbc.sql("""
                        SELECT id, variant_id, quantity - cancelled_quantity AS open, cancelled_quantity, quantity || ' × ' || product_name || ', size '
                               || size_label AS label FROM order_item WHERE order_id = :o
                        """)
                .param("o", orderId)
                .query((rs, n) -> open.put(rs.getLong("id"), new Open(rs.getLong("variant_id"), rs.getInt("open"),
                        rs.getInt("cancelled_quantity"), rs.getString("label"))))
                .list();
        int left = open.values().stream().mapToInt(Open::open).sum();
        int cancelling = 0;
        for (var e : units.entrySet()) {
            Open o = open.get(e.getKey());
            if (o == null || e.getValue() < 1 || e.getValue() > o.open()) {
                throw OrderAdminService.invalid("items", "Choose items and quantities that are still on this order.");
            }
            cancelling += e.getValue();
        }
        if (cancelling == 0) {
            throw OrderAdminService.invalid("items", "Choose at least one item to cancel.");
        }
        if (cancelling == left) {
            BigDecimal back = remaining(orderId);
            cancel(orderId, userId, reason, notify);
            return "PAID".equals(order.paymentStatus()) || "PARTIALLY_REFUNDED".equals(order.paymentStatus())
                    ? back : BigDecimal.ZERO.setScale(2);
        }
        for (var e : units.entrySet()) {
            Open o = open.get(e.getKey());
            if (o.variantId() > 0) {
                stock.restockSoldUnits(order.number(), o.variantId(), e.getValue());
            }
            jdbc.sql("UPDATE order_item SET cancelled_quantity = cancelled_quantity + :q WHERE id = :id")
                    .param("q", e.getValue()).param("id", e.getKey()).update();
        }
        // What was paid for the units, less what earlier refunds already gave back for them.
        RefundMath.Order charged = charged(orderId);
        List<RefundMath.Past> past = pastRefunds(orderId, null);
        BigDecimal rest = remaining(orderId);
        BigDecimal share = BigDecimal.ZERO.setScale(2);
        Map<Long, RefundMath.Part> parts = new LinkedHashMap<>();
        for (var e : units.entrySet()) {
            BigDecimal part = RefundMath.left(charged, e.getKey(), e.getValue(), open.get(e.getKey()).cancelled(), past)
                    .min(rest.subtract(share));
            parts.put(e.getKey(), new RefundMath.Part(e.getValue(), part));
            share = share.add(part);
        }
        String note = cancelling + " unit(s) cancelled: " + reason;
        RefundDone refund = share.signum() > 0 ? issueRefund(order, share, "ITEM_CANCELLED", reason, parts, userId) : null;
        history(orderId, "ORDER", order.status(), order.status(), note, userId);
        if (notify) {
            Lang l = order.lang();
            List<String> paragraphs = new ArrayList<>();
            paragraphs.add(l.t("We're sorry: we had to cancel part of order " + order.number() + ". Reason: " + reason,
                    "Nous sommes désolés : nous avons dû annuler une partie de la commande " + order.number() + ". Motif : " + reason));
            units.forEach((id, q) -> paragraphs.add(q + " × " + open.get(id).label().replaceFirst("^\\d+ × ", "")));
            paragraphs.add(refund == null
                    ? past.isEmpty() ? l.t("Nothing was charged for these items.", "Rien n’a été facturé pour ces articles.")
                            : l.t("These items were already refunded.", "Ces articles ont déjà été remboursés.")
                    : l.t("We've refunded " + l.money(refund.amount())
                                    + refundDestination(l, orderId, refund.cardPart(), refund.giftPart())
                                    + ". Card refunds can take 5 to 10 business days to appear.",
                            "Nous avons remboursé " + l.money(refund.amount())
                                    + refundDestination(l, orderId, refund.cardPart(), refund.giftPart())
                                    + ". Les remboursements sur carte peuvent prendre de 5 à 10 jours ouvrables à paraître."));
            paragraphs.add(l.t("The rest of your order is on its way as planned.", "Le reste de votre commande arrive comme prévu."));
            outbox.enqueueEmail(order.email(), new EmailContent(
                    l.t("Part of order " + order.number() + " was cancelled",
                            "Une partie de la commande " + order.number() + " a été annulée"),
                    EmailContent.hi(l, order.firstName()), paragraphs, viewOrder(l),
                    mail.link(l, orderUserId(orderId) == null ? "/track-order" : "/account/orders/" + order.number()),
                    questions(l), l));
            notifyOwner(order, l.t("Part of order " + order.number() + " was cancelled",
                    "Une partie de la commande " + order.number() + " a été annulée"), l.t("Reason: ", "Motif : ") + reason);
        }
        log.info("Order {}: {} unit(s) cancelled", order.number(), cancelling);
        return refund == null ? BigDecimal.ZERO.setScale(2) : refund.amount();
    }

    /** The in-app copy of an order email for the order's account (D99); guests get email only. */
    private void notifyOwner(OrderRow order, String title, String body) {
        notifications.notify(orderUserId(order.id()), Topic.ORDER, title, body, "/account/orders/" + order.number());
    }

    /** The order's account, or null for a guest order (single() refuses a null row value, so read it as a list). */
    private Long orderUserId(long orderId) {
        return jdbc.sql("SELECT user_id FROM customer_order WHERE id = :o").param("o", orderId)
                .query((rs, n) -> rs.getObject(1, Long.class)).list().stream().filter(java.util.Objects::nonNull)
                .findFirst().orElse(null);
    }

    /** The return this order replaces pairs for, if it is an exchange replacement. */
    Optional<Long> exchangeReturn(long orderId) {
        return jdbc.sql("SELECT exchange_return_id FROM customer_order WHERE id = :o AND exchange_return_id IS NOT NULL")
                .param("o", orderId).query(Long.class).optional();
    }

    /** One size sent instead of a returned pair; {@code sourceItemId} is the original order line. */
    public record ExchangeLine(long sourceItemId, long variantId, int quantity) {
    }

    /**
     * Creates the free replacement order of an exchange (Phase 11) and takes its sizes out of stock now, so they
     * are kept for the customer. It copies the original's customer, address and delivery, costs nothing, is
     * confirmed at once, and waits ({@code held_for_return}) until the returned pair arrives. Throws
     * {@link ErrorCode#OUT_OF_STOCK} when a size is gone. Returns the new order's id.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public long placeExchange(long originalOrderId, long returnId, String returnNumber, List<ExchangeLine> lines) {
        String number = newNumber();
        Instant now = clock.instant();
        long id = jdbc.sql("""
                        INSERT INTO customer_order (order_number, user_id, guest_token_hash, email, first_name, last_name, phone,
                            delivery_method, ship_line1, ship_line2, ship_city, ship_province, ship_postal_code, pickup_location_id,
                            tax_province, subtotal, discount, shipping, tax, total, expires_at, exchange_return_id, held_for_return,
                            locale, created_at, updated_at)
                        SELECT :number, user_id, guest_token_hash, email, first_name, last_name, phone,
                               CASE WHEN delivery_method = 'PICKUP' THEN 'PICKUP' ELSE 'STANDARD' END,
                               ship_line1, ship_line2, ship_city, ship_province, ship_postal_code, pickup_location_id,
                               tax_province, 0, 0, 0, 0, 0, :now, :ret, TRUE, locale, :now, :now
                        FROM customer_order WHERE id = :orig RETURNING id
                        """)
                .param("number", number).param("now", Timestamp.from(now)).param("ret", returnId).param("orig", originalOrderId)
                .query(Long.class).single();
        for (ExchangeLine l : lines) {
            jdbc.sql("""
                            INSERT INTO order_item (order_id, variant_id, sku, product_name, brand_name, colourway, size_label,
                                tax_category, unit_price, quantity, line_subtotal, discount, line_total)
                            SELECT :id, v.id, v.sku, oi.product_name, oi.brand_name, oi.colourway, v.size_label, oi.tax_category,
                                   0, :q, 0, 0, 0
                            FROM order_item oi JOIN product_variant v ON v.id = :v WHERE oi.id = :src
                            """)
                    .param("id", id).param("v", l.variantId()).param("q", l.quantity()).param("src", l.sourceItemId()).update();
        }
        String note = "Exchange for return " + returnNumber;
        history(id, "ORDER", null, "AWAITING_PAYMENT", note);
        history(id, "PAYMENT", null, "PENDING", null);
        for (ExchangeLine l : lines.stream().sorted(java.util.Comparator.comparingLong(ExchangeLine::variantId)).toList()) {
            stock.sellNow(l.variantId(), l.quantity(), number);
        }
        OrderRow order = lock(id);
        movePayment(order, "PAID", "No charge: " + note.toLowerCase(java.util.Locale.ROOT));
        moveOrder(order, "CONFIRMED", note + ": waits for the returned pair");
        log.info("Order {} placed as the exchange for {}", number, returnNumber);
        return id;
    }

    /** The returned pair arrived: the replacement can be picked and sent. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void releaseExchange(long orderId, String returnNumber, Long userId) {
        OrderRow order = lock(orderId);
        int changed = jdbc.sql("UPDATE customer_order SET held_for_return = FALSE, updated_at = now() WHERE id = :o AND held_for_return")
                .param("o", orderId).update();
        if (changed > 0) {
            history(orderId, "ORDER", order.status(), order.status(), "Return " + returnNumber + " received: ready to send", userId);
        }
    }

    /**
     * Cancels replacement units whose returned pair was refused at inspection (or the whole replacement when
     * none is left, or when the exchange is rejected). Stock goes back; nothing was charged, so nothing is
     * refunded. No email: the return's own email explains.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void cancelExchangeUnits(long orderId, Map<Long, Integer> units, String reason, Long userId) {
        if (units.isEmpty()) {
            return;
        }
        cancelUnits(orderId, units, reason, userId, false);
    }

    /** Cancels a whole replacement order (exchange rejected). */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void cancelExchange(long orderId, String reason, Long userId) {
        OrderRow order = lock(orderId);
        if (CANCELLABLE.contains(order.status())) {
            cancel(orderId, userId, reason, false);
        }
    }

    /** The replacement's lines, in the order of the exchange's items (one line each; two may have the same size). */
    @Transactional(readOnly = true)
    public List<Long> lineIds(long orderId) {
        return jdbc.sql("SELECT id FROM order_item WHERE order_id = :o ORDER BY id").param("o", orderId).query(Long.class).list();
    }

    /** Locks the order, so two refunds of it at the same moment are worked out one after the other. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void lockForRefund(long orderId) {
        lock(orderId);
    }

    /** Order number of an order id. */
    @Transactional(readOnly = true)
    public String number(long orderId) {
        return jdbc.sql("SELECT order_number FROM customer_order WHERE id = :o").param("o", orderId).query(String.class).single();
    }

    // --- reading -------------------------------------------------------------------------------

    /** An order of this account. */
    @Transactional(readOnly = true)
    public Optional<Long> userOrderId(String orderNumber, long userId) {
        return jdbc.sql("SELECT id FROM customer_order WHERE order_number = :n AND user_id = :u")
                .param("n", orderNumber).param("u", userId).query(Long.class).optional();
    }

    /** The pickup store of an order, or empty for delivered orders. */
    @Transactional(readOnly = true)
    public Optional<Long> pickupLocation(long orderId) {
        return jdbc.sql("SELECT pickup_location_id FROM customer_order WHERE id = :o AND pickup_location_id IS NOT NULL")
                .param("o", orderId).query(Long.class).optional();
    }

    /** Guest order lookup: the order number and the email it was placed with must both match. */
    @Transactional(readOnly = true)
    public Optional<Long> lookup(String orderNumber, String email) {
        return jdbc.sql("SELECT id FROM customer_order WHERE order_number = :n AND lower(email) = lower(:e)")
                .param("n", orderNumber.trim().toUpperCase(java.util.Locale.ROOT)).param("e", email.trim())
                .query(Long.class).optional();
    }

    /** The account's orders, newest first. Checkouts that expired or were replaced without payment are left out. */
    @Transactional(readOnly = true)
    public OrderPage customerOrders(long userId, int page, int pageSize) {
        String where = "user_id = :u AND NOT ((status = 'EXPIRED' OR replaced) AND paid_at IS NULL)";
        List<OrderSummary> items = jdbc.sql("""
                        SELECT o.order_number, o.status, o.payment_status, o.created_at, o.total, o.currency,
                               (SELECT COALESCE(SUM(quantity), 0) FROM order_item WHERE order_id = o.id) AS item_count,
                               (SELECT brand_name || ' ' || product_name FROM order_item WHERE order_id = o.id
                                ORDER BY id LIMIT 1) AS first_item
                        FROM customer_order o WHERE %s ORDER BY o.created_at DESC, o.id DESC LIMIT :limit OFFSET :offset
                        """.formatted(where))
                .param("u", userId).param("limit", pageSize).param("offset", (page - 1L) * pageSize)
                .query((rs, n) -> new OrderSummary(rs.getString("order_number"), rs.getString("status"),
                        rs.getString("payment_status"), rs.getTimestamp("created_at").toInstant(),
                        rs.getBigDecimal("total"), rs.getString("currency"), rs.getInt("item_count"),
                        rs.getString("first_item")))
                .list();
        long total = jdbc.sql("SELECT count(*) FROM customer_order WHERE " + where).param("u", userId)
                .query(Long.class).single();
        return new OrderPage(items, page, pageSize, total);
    }

    /** The order, if this visitor owns it: the signed-in account, or the guest bag it was bought from. */
    @Transactional(readOnly = true)
    public Optional<Long> ownedOrderId(String orderNumber, Long userId, String guestHash) {
        return jdbc.sql("""
                        SELECT id FROM customer_order WHERE order_number = :n
                          AND ((:user::BIGINT IS NOT NULL AND user_id = :user) OR (:guest::TEXT IS NOT NULL AND guest_token_hash = :guest))
                        """)
                .param("n", orderNumber).param("user", userId).param("guest", guestHash)
                .query(Long.class).optional();
    }

    @Transactional(readOnly = true)
    public OrderView view(long orderId) {
        List<ItemView> items = jdbc.sql("""
                        SELECT oi.sku, oi.product_name, oi.brand_name, oi.colourway, oi.size_label, oi.quantity, oi.unit_price,
                               oi.discount, oi.line_total, p.slug, oi.cancelled_quantity
                        FROM order_item oi
                        LEFT JOIN product_variant v ON v.id = oi.variant_id
                        LEFT JOIN colourway c ON c.id = v.colourway_id
                        LEFT JOIN product p ON p.id = c.product_id AND p.status IN ('ACTIVE', 'COMING_SOON')
                        WHERE oi.order_id = :id ORDER BY oi.id
                        """)
                .param("id", orderId)
                .query((rs, n) -> new ItemView(rs.getString("sku"), rs.getString("product_name"), rs.getString("brand_name"),
                        rs.getString("colourway"), rs.getString("size_label"), rs.getInt("quantity"),
                        rs.getBigDecimal("unit_price"), rs.getBigDecimal("discount"), rs.getBigDecimal("line_total"),
                        rs.getString("slug"), rs.getInt("cancelled_quantity")))
                .list();
        List<HistoryView> history = jdbc.sql("""
                        SELECT field, to_status, created_at, note FROM order_status_history WHERE order_id = :id
                        ORDER BY created_at, id
                        """)
                .param("id", orderId)
                .query((rs, n) -> new HistoryView(rs.getString("field"), rs.getString("to_status"),
                        rs.getTimestamp("created_at").toInstant(), rs.getString("note")))
                .list();
        List<ShipmentView> boxes = shipments.forOrder(orderId);
        List<TaxView> taxes = jdbc.sql("""
                        SELECT tax_type, rate, amount FROM order_tax WHERE order_id = :id
                        ORDER BY CASE tax_type WHEN 'GST' THEN 1 WHEN 'HST' THEN 2 ELSE 3 END
                        """)
                .param("id", orderId)
                .query((rs, n) -> new TaxView(rs.getString("tax_type"), rs.getBigDecimal("rate"), rs.getBigDecimal("amount")))
                .list();
        return jdbc.sql("""
                        SELECT o.*, l.name AS store_name, l.city AS store_city, g.last4 AS gift_last4, x.return_number AS exchange_for,
                               (SELECT CASE WHEN COUNT(*) FILTER (WHERE t.kind = 'EARN') = 0 THEN NULL ELSE SUM(t.points)::INT END
                                FROM loyalty_transaction t WHERE t.order_id = o.id AND t.kind IN ('EARN', 'EARN_REVERSAL')) AS points_earned
                        FROM customer_order o
                        LEFT JOIN location l ON l.id = o.pickup_location_id
                        LEFT JOIN gift_card g ON g.id = o.gift_card_id
                        LEFT JOIN return_request x ON x.id = o.exchange_return_id WHERE o.id = :id
                        """)
                .param("id", orderId)
                .query((rs, n) -> orderView(rs, items, taxes, history, boxes))
                .single();
    }

    private static OrderView orderView(ResultSet rs, List<ItemView> items, List<TaxView> taxes, List<HistoryView> history,
                                       List<ShipmentView> boxes) throws SQLException {
        List<String> address = new ArrayList<>();
        if (rs.getString("ship_line1") != null) {
            address.add(rs.getString("ship_line1"));
            if (rs.getString("ship_line2") != null && !rs.getString("ship_line2").isBlank()) {
                address.add(rs.getString("ship_line2"));
            }
            address.add(rs.getString("ship_city") + ", " + rs.getString("ship_province") + " " + rs.getString("ship_postal_code"));
        }
        String store = rs.getString("store_name") == null ? null : rs.getString("store_name") + ", " + rs.getString("store_city");
        Timestamp paid = rs.getTimestamp("paid_at");
        Timestamp cancelled = rs.getTimestamp("cancelled_at");
        return new OrderView(rs.getString("order_number"), rs.getString("status"), rs.getString("payment_status"),
                rs.getString("email"), rs.getString("first_name"), rs.getString("delivery_method"), address, store, items,
                rs.getBigDecimal("subtotal"), rs.getBigDecimal("discount"), rs.getString("coupon_code"),
                rs.getString("promotion_name"), rs.getBigDecimal("promotion_discount"),
                rs.getBigDecimal("shipping"), taxes, rs.getBigDecimal("tax"), rs.getBigDecimal("total"),
                rs.getString("gift_last4"), rs.getBigDecimal("gift_card_amount"),
                rs.getString("currency"), rs.getTimestamp("created_at").toInstant(),
                paid == null ? null : paid.toInstant(), rs.getTimestamp("expires_at").toInstant(),
                cancelled == null ? null : cancelled.toInstant(),
                CANCELLABLE.contains(rs.getString("status")) && rs.getString("exchange_for") == null,
                paid != null, history, boxes, rs.getString("exchange_for"), rs.getBoolean("held_for_return"),
                rs.getInt("reward_points"), rs.getBigDecimal("reward_discount"), (Integer) rs.getObject("points_earned"));
    }

    // --- helpers -------------------------------------------------------------------------------

    record OrderRow(long id, String number, String status, String paymentStatus, Long cartId, String email,
                            String firstName, BigDecimal total, String deliveryMethod, Lang lang) {
    }

    private static final String ORDER_COLUMNS =
            "o.id, o.order_number, o.status, o.payment_status, o.cart_id, o.email, o.first_name, o.total, o.delivery_method, o.locale";

    private static OrderRow orderRow(ResultSet rs) throws SQLException {
        return new OrderRow(rs.getLong("id"), rs.getString("order_number"), rs.getString("status"),
                rs.getString("payment_status"), (Long) rs.getObject("cart_id"), rs.getString("email"),
                rs.getString("first_name"), rs.getBigDecimal("total"), rs.getString("delivery_method"),
                Lang.of(rs.getString("locale")));
    }

    /** Locks the order row for a change. Package-private for the staff order service. */
    OrderRow lock(long id) {
        return jdbc.sql("SELECT " + ORDER_COLUMNS + " FROM customer_order o WHERE o.id = :id FOR UPDATE")
                .param("id", id).query((rs, n) -> orderRow(rs)).single();
    }

    private Optional<OrderRow> lockByPayment(String providerRef) {
        return jdbc.sql("SELECT " + ORDER_COLUMNS + " FROM customer_order o JOIN payment p ON p.order_id = o.id "
                        + "WHERE p.provider_ref = :ref FOR UPDATE OF o")
                .param("ref", providerRef).query((rs, n) -> orderRow(rs)).optional();
    }

    private List<NewLine> lines(long orderId) {
        return jdbc.sql("""
                        SELECT variant_id, sku, product_name, brand_name, colourway, size_label, tax_category, unit_price,
                               quantity, line_subtotal, discount FROM order_item WHERE order_id = :id AND variant_id IS NOT NULL
                        """)
                .param("id", orderId)
                .query((rs, n) -> new NewLine(rs.getLong("variant_id"), rs.getString("sku"), rs.getString("product_name"),
                        rs.getString("brand_name"), rs.getString("colourway"), rs.getString("size_label"),
                        rs.getString("tax_category"), rs.getBigDecimal("unit_price"), rs.getInt("quantity"),
                        rs.getBigDecimal("line_subtotal"), rs.getBigDecimal("discount")))
                .list();
    }

    private void moveOrder(OrderRow order, String to, String note) {
        moveOrder(order, to, note, null);
    }

    void moveOrder(OrderRow order, String to, String note, Long userId) {
        if (!OrderStatuses.orderMayMove(order.status(), to)) {
            throw new IllegalStateException("Order " + order.number() + " cannot go from " + order.status() + " to " + to);
        }
        jdbc.sql("UPDATE customer_order SET status = :s, version = version + 1, updated_at = now() WHERE id = :id")
                .param("s", to).param("id", order.id()).update();
        history(order.id(), "ORDER", order.status(), to, note, userId);
        if ("DELIVERED".equals(to) || "COLLECTED".equals(to)) {
            // Points are posted on delivery or pickup (spec section 16).
            rewards.orderCompleted(order.id());
        }
    }

    private void movePayment(OrderRow order, String to, String note) {
        movePayment(order, to, note, null);
    }

    void movePayment(OrderRow order, String to, String note, Long userId) {
        if (!OrderStatuses.paymentMayMove(order.paymentStatus(), to)) {
            throw new IllegalStateException("Payment of " + order.number() + " cannot go from " + order.paymentStatus() + " to " + to);
        }
        jdbc.sql("""
                        UPDATE customer_order SET payment_status = :s, paid_at = CASE WHEN :s = 'PAID' THEN :now ELSE paid_at END,
                            version = version + 1, updated_at = now() WHERE id = :id
                        """)
                .param("s", to).param("now", Timestamp.from(clock.instant())).param("id", order.id()).update();
        history(order.id(), "PAYMENT", order.paymentStatus(), to, note, userId);
    }

    /** What is left to refund: total minus every refund so far. */
    BigDecimal remaining(long orderId) {
        return jdbc.sql("SELECT total - refunded_total FROM customer_order WHERE id = :id").param("id", orderId)
                .query(BigDecimal.class).single();
    }

    private void history(long orderId, String field, String from, String to, String note) {
        history(orderId, field, from, to, note, null);
    }

    void history(long orderId, String field, String from, String to, String note, Long userId) {
        jdbc.sql("""
                        INSERT INTO order_status_history (order_id, field, from_status, to_status, note, user_id, created_at)
                        VALUES (:id, :field, :from, :to, :note, :user, :now)
                        """)
                .param("id", orderId).param("field", field).param("from", from).param("to", to).param("note", note)
                .param("user", userId, java.sql.Types.BIGINT)
                .param("now", Timestamp.from(clock.instant())).update();
    }

    /** After confirming: empty the bought sizes from the bag and queue the confirmation email. */
    private void confirmed(OrderRow order) {
        List<NewLine> lines = lines(order.id());
        if (order.cartId() != null) {
            carts.removeOrdered(order.cartId(), lines.stream().map(NewLine::variantId).toList());
        }
        Lang l = order.lang();
        boolean pickup = "PICKUP".equals(order.deliveryMethod());
        List<String> paragraphs = new ArrayList<>();
        paragraphs.add(l.t("Thanks for your order. We have received your payment and order " + order.number() + " is confirmed.",
                "Merci de votre commande. Nous avons reçu votre paiement et la commande " + order.number() + " est confirmée."));
        for (NewLine line : lines) {
            paragraphs.add(line.quantity() + " × " + line.brandName() + " " + line.productName() + ", " + line.colourway()
                    + l.t(", size ", ", pointure ") + line.sizeLabel());
        }
        GiftPart gift = giftPart(order.id());
        paragraphs.add(l.t("Total: " + l.money(order.total()) + " (CAD, tax included)"
                        + (gift.amount().signum() > 0 ? ", of which " + l.money(gift.amount()) + " paid by gift card." : "."),
                "Total : " + l.money(order.total()) + " (CAD, taxes comprises)"
                        + (gift.amount().signum() > 0 ? ", dont " + l.money(gift.amount()) + " payés par carte-cadeau." : ".")));
        paragraphs.add(pickup
                ? l.t("We'll email you when it's ready to collect at the store.",
                        "Nous vous écrirons quand elle sera prête à ramasser au magasin.")
                : l.t("We'll email you the tracking link when it ships.",
                        "Nous vous enverrons le lien de suivi à l’expédition."));
        outbox.enqueueEmail(order.email(), new EmailContent(
                l.t("Order " + order.number() + " confirmed", "Commande " + order.number() + " confirmée"),
                EmailContent.hi(l, order.firstName()), paragraphs, viewOrder(l),
                mail.link(l, "/checkout/confirmation/" + order.number()), questions(l), l));
        notifyOwner(order, l.t("Order " + order.number() + " confirmed", "Commande " + order.number() + " confirmée"), pickup
                ? l.t("We've received your payment. We'll let you know when it's ready to collect.",
                        "Nous avons reçu votre paiement. Nous vous dirons quand elle sera prête à ramasser.")
                : l.t("We've received your payment. We'll let you know when it ships.",
                        "Nous avons reçu votre paiement. Nous vous dirons quand elle sera expédiée."));
        log.info("Order {} confirmed", order.number());
    }

    static String money(BigDecimal amount) {
        return "$" + amount.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    private static String newNumber() {
        StringBuilder b = new StringBuilder("BS-");
        for (int i = 0; i < 8; i++) {
            b.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return b.toString();
    }
}
