package com.blockandsole.order;

import com.blockandsole.cart.CartService;
import com.blockandsole.inventory.StockService;
import com.blockandsole.notification.EmailContent;
import com.blockandsole.notification.MailSettings;
import com.blockandsole.notification.OutboxService;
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
import com.blockandsole.pricing.CouponService.CouponCustomer;
import com.blockandsole.shared.error.ApiException;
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
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
    private final MailSettings mail;
    private final CartService carts;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ShipmentService shipments;

    /** The customer may cancel until the order is packed (spec section 11). */
    static final Set<String> CANCELLABLE = Set.of("AWAITING_PAYMENT", "CONFIRMED", "PROCESSING");

    OrderService(JdbcClient jdbc, StockService stock, CouponService coupons, OutboxService outbox, MailSettings mail,
                 CartService carts, TransactionTemplate tx, Clock clock, ShipmentService shipments) {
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

    @Transactional(readOnly = true)
    public Optional<Placed> findByRequest(String ownerKey, String idempotencyKey) {
        return jdbc.sql("SELECT order_id FROM checkout_request WHERE owner_key = :o AND idempotency_key = :k")
                .param("o", ownerKey).param("k", idempotencyKey).query(Long.class).optional().map(this::placed);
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
                            coupon_id, coupon_code, promotion_id, promotion_name, promotion_discount, expires_at,
                            created_at, updated_at)
                        VALUES (:number, :user, :cart, :guest, :email, :first, :last, :phone, :delivery, :l1, :l2, :city,
                            :prov, :postal, :pickup, :taxProv, :subtotal, :discount, :shipping, :tax, :total, :coupon,
                            :code, :promotion, :promotionName, :promotionDiscount, :expires, :now, :now)
                        RETURNING id
                        """)
                .param("number", number).param("user", o.userId()).param("cart", o.cartId())
                .param("guest", o.guestTokenHash()).param("email", o.email()).param("first", o.firstName())
                .param("last", o.lastName()).param("phone", o.phone()).param("delivery", o.deliveryMethod())
                .param("l1", o.line1()).param("l2", o.line2()).param("city", o.city()).param("prov", o.province())
                .param("postal", o.postalCode()).param("pickup", o.pickupLocationId()).param("taxProv", o.taxProvince())
                .param("subtotal", o.subtotal()).param("discount", o.discount()).param("shipping", o.shipping())
                .param("tax", o.tax()).param("total", o.total()).param("coupon", o.couponId())
                .param("code", o.couponCode()).param("promotion", o.promotionId())
                .param("promotionName", o.promotionName()).param("promotionDiscount", o.promotionDiscount())
                .param("expires", Timestamp.from(now.plus(StockService.RESERVATION_TTL)))
                .param("now", Timestamp.from(now))
                .query(Long.class).single();
        jdbc.sql("INSERT INTO checkout_request (owner_key, idempotency_key, order_id) VALUES (:o, :k, :id)")
                .param("o", o.ownerKey()).param("k", o.idempotencyKey()).param("id", id).update();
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
        for (NewLine l : o.lines()) {
            stock.reserve(l.variantId(), l.quantity(), number);
        }
        if (o.couponId() != null) {
            coupons.claim(o.couponId(), new CouponCustomer(o.userId(), o.email()), number);
        }
        log.info("Order {} placed ({} line(s), total {})", number, o.lines().size(), o.total());
        return placed(id);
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
                               (SELECT p.provider_ref FROM payment p WHERE p.order_id = o.id
                                ORDER BY p.status = 'SUCCEEDED' DESC, p.id DESC LIMIT 1) AS provider_ref
                        FROM customer_order o WHERE o.id = :id
                        """)
                .param("id", orderId)
                .query((rs, n) -> new Placed(rs.getLong("id"), rs.getString("order_number"), rs.getString("status"),
                        rs.getString("payment_status"), rs.getBigDecimal("total"), rs.getString("currency"),
                        rs.getString("email"), rs.getTimestamp("expires_at").toInstant(), rs.getString("provider_ref")))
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
        if (stock.activeUnits(order.number()) < ordered) {
            // Part of the 15-minute hold lapsed just before the payment arrived: settle it like a late payment.
            stock.release(order.number());
            coupons.release(order.number());
            moveOrder(order, "EXPIRED", "Stock hold lapsed before payment arrived");
            movePayment(order, "PAID", "Payment arrived after the stock hold lapsed");
            return PaidOutcome.LATE;
        }
        stock.consume(order.number());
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

    /**
     * A payment arrived for an expired order: hold the stock again and confirm, or, if it is gone, cancel
     * the order, refund in full through the outbox and tell the customer. Each branch is one transaction.
     */
    public void resolveLatePayment(long orderId) {
        Boolean settled = tx.execute(s -> {
            OrderRow order = lock(orderId);
            if (!"CANCELLED".equals(order.status()) || !"PAID".equals(order.paymentStatus())) {
                return false;
            }
            // The customer cancelled while the payment was on its way: give the money back.
            refundInFull(order, "Payment arrived after the order was cancelled: refunded in full");
            outbox.enqueueEmail(order.email(), new EmailContent("Your order " + order.number() + " was refunded",
                    "Hi " + order.firstName() + ",",
                    List.of("Your payment for order " + order.number() + " arrived after the order was cancelled.",
                            "We have refunded " + money(order.total()) + " in full to your payment method. It can take 5 to 10 business days to appear."),
                    "Keep shopping", mail.link("/"), "Questions? Just reply to this email."));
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
                for (NewLine l : lines(orderId)) {
                    stock.reserve(l.variantId(), l.quantity(), order.number());
                }
                stock.consume(order.number());
                moveOrder(order, "CONFIRMED", "Late payment: stock held again");
                confirmed(order);
            });
        } catch (ApiException e) {
            if (e.code() != ErrorCode.OUT_OF_STOCK) {
                throw e;
            }
            tx.executeWithoutResult(s -> {
                OrderRow order = lock(orderId);
                if (!"EXPIRED".equals(order.status())) {
                    return;
                }
                String ref = jdbc.sql("SELECT provider_ref FROM payment WHERE order_id = :id AND status = 'SUCCEEDED'")
                        .param("id", orderId).query(String.class).single();
                jdbc.sql("UPDATE payment SET status = 'REFUND_PENDING', updated_at = now() WHERE provider_ref = :ref")
                        .param("ref", ref).update();
                outbox.enqueueTask("PAYMENT_REFUND", ref, order.number());
                moveOrder(order, "CANCELLED", "Late payment: items no longer available");
                jdbc.sql("UPDATE customer_order SET refunded_total = total WHERE id = :id").param("id", orderId).update();
                movePayment(order, "REFUNDED", "Refunded in full automatically");
                outbox.enqueueEmail(order.email(), new EmailContent("Your order " + order.number() + " was refunded",
                        "Hi " + order.firstName() + ",",
                        List.of("Your payment for order " + order.number() + " reached us after the 15 minutes we hold items for, "
                                        + "and some of them have sold out since.",
                                "We have cancelled the order and refunded " + money(order.total())
                                        + " in full to your payment method. It can take 5 to 10 business days to appear."),
                        "Keep shopping", mail.link("/"), "Questions? Just reply to this email."));
            });
            log.info("Order {} refunded: paid after expiry and out of stock", orderId);
        }
    }

    /** Expires unpaid orders that passed their 15 minutes, then settles any late payments. Returns how many expired. */
    public int expireDue() {
        Integer expired = tx.execute(s -> {
            List<Long> due = jdbc.sql("""
                            SELECT id FROM customer_order WHERE status = 'AWAITING_PAYMENT' AND expires_at <= :now
                            ORDER BY expires_at LIMIT 50 FOR UPDATE SKIP LOCKED
                            """)
                    .param("now", Timestamp.from(clock.instant())).query(Long.class).list();
            for (long id : due) {
                OrderRow order = lock(id);
                moveOrder(order, "EXPIRED", "Not paid within 15 minutes");
                stock.release(order.number());
                coupons.release(order.number());
                List<String> open = jdbc.sql("""
                                UPDATE payment SET status = 'CANCELLED', updated_at = now()
                                WHERE order_id = :id AND status = 'PENDING' RETURNING provider_ref
                                """).param("id", id).query(String.class).list();
                open.forEach(ref -> outbox.enqueueTask("PAYMENT_CANCEL", ref, order.number()));
            }
            return due.size();
        });
        List<Long> late = jdbc.sql("SELECT id FROM customer_order WHERE status = 'EXPIRED' AND payment_status = 'PAID' LIMIT 20")
                .query(Long.class).list();
        late.forEach(this::resolveLatePayment);
        if (expired != null && expired > 0) {
            log.info("Expired {} unpaid order(s)", expired);
        }
        return expired == null ? 0 : expired;
    }

    /** Provider confirmed a refund. */
    @Transactional
    public void refundCompleted(String providerRef) {
        jdbc.sql("UPDATE payment SET status = 'REFUNDED', updated_at = now() WHERE provider_ref = :ref AND status = 'REFUND_PENDING'")
                .param("ref", providerRef).update();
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
        OrderRow order = lock(orderId);
        if (!CANCELLABLE.contains(order.status())) {
            throw new ApiException(ErrorCode.ORDER_NOT_CANCELLABLE, "CANCELLED".equals(order.status())
                    ? "This order is already cancelled." : "This order can no longer be cancelled: it has been packed.");
        }
        boolean paid = "PAID".equals(order.paymentStatus()) || "PARTIALLY_REFUNDED".equals(order.paymentStatus());
        BigDecimal back = remaining(order.id());
        if ("AWAITING_PAYMENT".equals(order.status())) {
            stock.release(order.number());
            coupons.release(order.number());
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
        jdbc.sql("UPDATE customer_order SET cancelled_at = :now WHERE id = :id")
                .param("now", Timestamp.from(clock.instant())).param("id", orderId).update();
        List<String> paragraphs = new ArrayList<>();
        paragraphs.add(staffReason == null ? "Order " + order.number() + " is cancelled, as you asked."
                : "We're sorry: we had to cancel order " + order.number() + ". Reason: " + staffReason);
        paragraphs.add(paid
                ? "We have refunded " + money(back) + " to your payment method. It can take 5 to 10 business days to appear."
                : "Nothing was charged.");
        outbox.enqueueEmail(order.email(), new EmailContent("Order " + order.number() + " cancelled",
                "Hi " + order.firstName() + ",", paragraphs, "Keep shopping", mail.link("/"),
                "Questions? Just reply to this email."));
        log.info("Order {} cancelled by {}", order.number(), staffReason == null ? "the customer" : "staff");
    }

    /** Marks the succeeded payment for refund (sent to the provider by the outbox) and the order refunded. */
    private void refundInFull(OrderRow order, String note) {
        jdbc.sql("UPDATE customer_order SET refunded_total = total WHERE id = :id").param("id", order.id()).update();
        jdbc.sql("""
                        UPDATE payment SET status = 'REFUND_PENDING', updated_at = now()
                        WHERE order_id = :id AND status = 'SUCCEEDED' RETURNING provider_ref
                        """).param("id", order.id()).query(String.class).list()
                .forEach(ref -> outbox.enqueueTask("PAYMENT_REFUND", ref, order.number()));
        movePayment(order, "REFUNDED", note);
    }

    // --- reading -------------------------------------------------------------------------------

    /** An order of this account. */
    @Transactional(readOnly = true)
    public Optional<Long> userOrderId(String orderNumber, long userId) {
        return jdbc.sql("SELECT id FROM customer_order WHERE order_number = :n AND user_id = :u")
                .param("n", orderNumber).param("u", userId).query(Long.class).optional();
    }

    /** Guest order lookup: the order number and the email it was placed with must both match. */
    @Transactional(readOnly = true)
    public Optional<Long> lookup(String orderNumber, String email) {
        return jdbc.sql("SELECT id FROM customer_order WHERE order_number = :n AND lower(email) = lower(:e)")
                .param("n", orderNumber.trim().toUpperCase(java.util.Locale.ROOT)).param("e", email.trim())
                .query(Long.class).optional();
    }

    /** The account's orders, newest first. Checkouts that expired without payment are left out. */
    @Transactional(readOnly = true)
    public OrderPage customerOrders(long userId, int page, int pageSize) {
        String where = "user_id = :u AND NOT (status = 'EXPIRED' AND paid_at IS NULL)";
        List<OrderSummary> items = jdbc.sql("""
                        SELECT o.order_number, o.status, o.payment_status, o.created_at, o.total, o.currency,
                               (SELECT COALESCE(SUM(quantity), 0) FROM order_item WHERE order_id = o.id) AS item_count,
                               (SELECT brand_name || ' ' || product_name FROM order_item WHERE order_id = o.id
                                ORDER BY id LIMIT 1) AS first_item
                        FROM customer_order o WHERE %s ORDER BY o.created_at DESC, o.id DESC LIMIT :limit OFFSET :offset
                        """.formatted(where))
                .param("u", userId).param("limit", pageSize).param("offset", (page - 1) * pageSize)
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
                               oi.discount, oi.line_total, p.slug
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
                        rs.getString("slug")))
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
                        SELECT o.*, l.name AS store_name, l.city AS store_city FROM customer_order o
                        LEFT JOIN location l ON l.id = o.pickup_location_id WHERE o.id = :id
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
                rs.getString("currency"), rs.getTimestamp("created_at").toInstant(),
                paid == null ? null : paid.toInstant(), rs.getTimestamp("expires_at").toInstant(),
                cancelled == null ? null : cancelled.toInstant(), CANCELLABLE.contains(rs.getString("status")),
                paid != null, history, boxes);
    }

    // --- helpers -------------------------------------------------------------------------------

    record OrderRow(long id, String number, String status, String paymentStatus, Long cartId, String email,
                            String firstName, BigDecimal total, String deliveryMethod) {
    }

    private static final String ORDER_COLUMNS =
            "o.id, o.order_number, o.status, o.payment_status, o.cart_id, o.email, o.first_name, o.total, o.delivery_method";

    private static OrderRow orderRow(ResultSet rs) throws SQLException {
        return new OrderRow(rs.getLong("id"), rs.getString("order_number"), rs.getString("status"),
                rs.getString("payment_status"), (Long) rs.getObject("cart_id"), rs.getString("email"),
                rs.getString("first_name"), rs.getBigDecimal("total"), rs.getString("delivery_method"));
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
        List<String> paragraphs = new ArrayList<>();
        paragraphs.add("Thanks for your order. We have received your payment and order " + order.number() + " is confirmed.");
        for (NewLine l : lines) {
            paragraphs.add(l.quantity() + " × " + l.brandName() + " " + l.productName() + ", " + l.colourway()
                    + ", size " + l.sizeLabel());
        }
        paragraphs.add("Total paid: " + money(order.total()) + " (CAD, tax included).");
        paragraphs.add("PICKUP".equals(order.deliveryMethod())
                ? "We'll email you when it's ready to collect at the store."
                : "We'll email you the tracking link when it ships.");
        outbox.enqueueEmail(order.email(), new EmailContent("Order " + order.number() + " confirmed",
                "Hi " + order.firstName() + ",", paragraphs, "View your order",
                mail.link("/checkout/confirmation/" + order.number()), "Questions? Just reply to this email."));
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
