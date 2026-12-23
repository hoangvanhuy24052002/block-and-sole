package com.blockandsole.order;

import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.admin.AuditService;
import com.blockandsole.auth.CurrentUser;
import com.blockandsole.auth.StaffScope;
import com.blockandsole.giftcard.GiftCardService;
import com.blockandsole.notification.EmailContent;
import com.blockandsole.notification.MailSettings;
import com.blockandsole.notification.OutboxService;
import com.blockandsole.notification.InAppNotificationService;
import com.blockandsole.notification.InAppNotificationService.Topic;
import com.blockandsole.order.OrderAdminApi.Actions;
import com.blockandsole.order.OrderAdminApi.CancelInput;
import com.blockandsole.order.OrderAdminApi.Customer;
import com.blockandsole.order.OrderAdminApi.Event;
import com.blockandsole.order.OrderAdminApi.Item;
import com.blockandsole.order.OrderAdminApi.LineQuantity;
import com.blockandsole.order.OrderAdminApi.Note;
import com.blockandsole.order.OrderAdminApi.NoteInput;
import com.blockandsole.order.OrderAdminApi.OrderView;
import com.blockandsole.order.OrderAdminApi.Page;
import com.blockandsole.order.OrderAdminApi.Queue;
import com.blockandsole.order.OrderAdminApi.Refund;
import com.blockandsole.order.OrderAdminApi.RefundInput;
import com.blockandsole.order.OrderAdminApi.ShipInput;
import com.blockandsole.order.OrderAdminApi.Shipment;
import com.blockandsole.order.OrderAdminApi.ShipmentItem;
import com.blockandsole.order.OrderAdminApi.Store;
import com.blockandsole.order.OrderApi.TaxView;
import com.blockandsole.order.OrderService.OrderRow;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.i18n.Lang;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import com.blockandsole.shipping.CarrierProvider;
import com.blockandsole.shipping.ShipmentService;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orders for staff (spec sections 11 and 14): the list and queue, the order with its timeline, and each
 * step: start picking, pack, ship in one or more boxes, out for delivery, delivered, ready for pickup,
 * collected, cancel, refund and internal notes. Every step checks the order's current status under a row
 * lock, writes the status history and the audit log, and queues the customer's email in the same transaction.
 * <ul>
 *   <li>{@code order.view} reads every order; {@code order.manage} does every step but refunds;
 *       {@code refund.issue} refunds.</li>
 *   <li>{@code pickup.manage} without {@code order.view} (store staff) sees and prepares only pickup orders
 *       of the assigned store.</li>
 * </ul>
 */
@Service
public class OrderAdminService {

    private static final Logger log = LoggerFactory.getLogger(OrderAdminService.class);

    /** Steps where the oldest order should be handled first. */
    private static final Set<String> WORK = Set.of("CONFIRMED", "PROCESSING", "PACKED", "READY_FOR_PICKUP");
    private static final Set<String> STATUSES = Set.of("AWAITING_PAYMENT", "CONFIRMED", "PROCESSING", "PACKED",
            "SHIPPED", "OUT_FOR_DELIVERY", "DELIVERED", "READY_FOR_PICKUP", "COLLECTED", "CANCELLED", "EXPIRED");
    private static final Set<String> PAYMENTS = Set.of("PENDING", "PAID", "FAILED", "PARTIALLY_REFUNDED", "REFUNDED");

    private final JdbcClient jdbc;
    private final OrderService orders;
    private final ShipmentService shipments;
    private final CarrierProvider carriers;
    private final OutboxService outbox;
    private final InAppNotificationService notifications;
    private final MailSettings mail;
    private final AuditService audit;
    private final StaffScope scope;
    private final Clock clock;
    private final GiftCardService giftCards;

    OrderAdminService(JdbcClient jdbc, OrderService orders, ShipmentService shipments, CarrierProvider carriers,
                      OutboxService outbox, MailSettings mail, AuditService audit, StaffScope scope, Clock clock,
                      GiftCardService giftCards, InAppNotificationService notifications) {
        this.notifications = notifications;
        this.giftCards = giftCards;
        this.jdbc = jdbc;
        this.orders = orders;
        this.shipments = shipments;
        this.carriers = carriers;
        this.outbox = outbox;
        this.mail = mail;
        this.audit = audit;
        this.scope = scope;
        this.clock = clock;
    }

    /** Who is acting and what they may do; {@code store} is the assigned store of store staff. */
    record Actor(long id, boolean view, boolean manage, boolean pickup, boolean refund, Long store) {

        boolean handles(Head h) {
            return manage || (pickup && store != null && "PICKUP".equals(h.delivery()) && store.equals(h.pickupLocationId()));
        }

        boolean sees(Head h) {
            return view || handles(h);
        }
    }

    Actor actor() {
        long id = CurrentUser.id();
        boolean pickup = CurrentUser.has("pickup.manage");
        return new Actor(id, CurrentUser.has("order.view"), CurrentUser.has("order.manage"), pickup,
                CurrentUser.has("refund.issue"), pickup ? scope.assignedStore(id).orElse(null) : null);
    }

    record Head(long id, String number, String status, String payment, String delivery, Long pickupLocationId,
                Long userId, String email, String firstName, Lang lang) {
    }

    // --- list -----------------------------------------------------------------------------------

    public record Filters(String q, String status, String payment, String delivery, Long storeId, LocalDate from,
                         LocalDate to, int page, int pageSize) {
    }

    @Transactional(readOnly = true)
    public Page<OrderAdminApi.OrderRow> list(Filters f) {
        Actor a = actor();
        int page = Math.max(1, f.page());
        int size = Math.min(Math.max(1, f.pageSize()), 100);
        StringBuilder where = new StringBuilder("NOT ((o.status = 'EXPIRED' OR o.replaced) AND o.paid_at IS NULL AND :status::TEXT IS NULL)");
        Map<String, Object> p = new LinkedHashMap<>();
        String status = blank(f.status());
        if (status != null && !STATUSES.contains(status)) {
            throw invalid("status", "Unknown status.");
        }
        p.put("status", status);
        if (status != null) {
            where.append(" AND o.status = :status");
        }
        String payment = blank(f.payment());
        if (payment != null) {
            if (!PAYMENTS.contains(payment)) {
                throw invalid("payment", "Unknown payment status.");
            }
            where.append(" AND o.payment_status = :payment");
            p.put("payment", payment);
        }
        String delivery = blank(f.delivery());
        if ("SHIP".equals(delivery)) {
            where.append(" AND o.delivery_method <> 'PICKUP'");
        } else if ("PICKUP".equals(delivery)) {
            where.append(" AND o.delivery_method = 'PICKUP'");
        }
        if (f.storeId() != null) {
            where.append(" AND o.pickup_location_id = :store");
            p.put("store", f.storeId());
        }
        if (!a.view()) {
            // Store staff: pickup orders of their own store only.
            where.append(" AND o.delivery_method = 'PICKUP' AND o.pickup_location_id = :own");
            p.put("own", a.store() == null ? -1L : a.store());
        }
        String q = blank(f.q());
        if (q != null) {
            where.append("""
                     AND (o.order_number ILIKE :q OR o.email ILIKE :q
                          OR (o.first_name || ' ' || o.last_name) ILIKE :q)""");
            p.put("q", "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        if (f.from() != null) {
            where.append(" AND o.created_at >= (:from::DATE)::TIMESTAMP AT TIME ZONE 'America/Toronto'");
            p.put("from", f.from().toString());
        }
        if (f.to() != null) {
            where.append(" AND o.created_at < ((:to::DATE + 1)::TIMESTAMP AT TIME ZONE 'America/Toronto')");
            p.put("to", f.to().toString());
        }
        String order = status != null && WORK.contains(status) ? "o.created_at, o.id" : "o.created_at DESC, o.id DESC";
        var select = jdbc.sql("""
                SELECT o.order_number, o.status, o.payment_status, o.delivery_method, o.first_name, o.last_name, o.email,
                       o.user_id, o.total, o.refunded_total, o.created_at, l.name AS store,
                       (SELECT COALESCE(SUM(quantity), 0) FROM order_item WHERE order_id = o.id) AS items
                FROM customer_order o LEFT JOIN location l ON l.id = o.pickup_location_id
                WHERE %s ORDER BY %s LIMIT :limit OFFSET :offset
                """.formatted(where, order));
        var count = jdbc.sql("SELECT count(*) FROM customer_order o WHERE " + where);
        for (var e : p.entrySet()) {
            select = select.param(e.getKey(), e.getValue());
            count = count.param(e.getKey(), e.getValue());
        }
        List<OrderAdminApi.OrderRow> items = select.param("limit", size).param("offset", (page - 1L) * size)
                .query((rs, n) -> new OrderAdminApi.OrderRow(rs.getString("order_number"), rs.getString("status"),
                        rs.getString("payment_status"), rs.getString("delivery_method"),
                        rs.getString("first_name") + " " + rs.getString("last_name"), rs.getString("email"),
                        rs.getObject("user_id") == null, rs.getInt("items"), rs.getBigDecimal("total"),
                        rs.getBigDecimal("refunded_total"), rs.getString("store"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
        return new Page<>(items, page, size, count.query(Long.class).single());
    }

    /** Orders waiting at each step, for the queue tabs. Store staff count their store's pickups only. */
    @Transactional(readOnly = true)
    public Queue queue() {
        Actor a = actor();
        String limit = a.view() ? "" : " AND delivery_method = 'PICKUP' AND pickup_location_id = :own";
        return jdbc.sql("""
                        SELECT count(*) FILTER (WHERE status = 'CONFIRMED' AND NOT held_for_return) AS to_pick,
                               count(*) FILTER (WHERE status = 'PROCESSING') AS picking,
                               count(*) FILTER (WHERE status = 'PACKED' AND delivery_method <> 'PICKUP') AS to_ship,
                               count(*) FILTER (WHERE status = 'READY_FOR_PICKUP') AS ready,
                               count(*) FILTER (WHERE status IN ('SHIPPED', 'OUT_FOR_DELIVERY')) AS shipped
                        FROM customer_order WHERE status IN ('CONFIRMED', 'PROCESSING', 'PACKED', 'READY_FOR_PICKUP',
                            'SHIPPED', 'OUT_FOR_DELIVERY')""" + limit)
                .param("own", a.store() == null ? -1L : a.store())
                .query((rs, n) -> new Queue(rs.getLong("to_pick"), rs.getLong("picking"), rs.getLong("to_ship"),
                        rs.getLong("ready"), rs.getLong("shipped")))
                .single();
    }

    // --- one order ------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public OrderView get(String number) {
        Actor a = actor();
        Head h = head(number);
        if (!a.sees(h)) {
            throw ApiException.notFound("Order");
        }
        return view(h, a);
    }

    /** Starts picking: CONFIRMED to PROCESSING. */
    @Transactional
    public OrderView start(String number) {
        Boolean held = jdbc.sql("SELECT held_for_return FROM customer_order WHERE order_number = :n")
                .param("n", number.trim().toUpperCase(Locale.ROOT)).query(Boolean.class).optional().orElse(false);
        if (held) {
            throw state("This exchange waits for the returned pair. It can be picked once the return is received.");
        }
        return step(number, "CONFIRMED", "PROCESSING", "Picking started", "order.pick",
                "This order isn't waiting to be picked.");
    }

    /** Everything is in the box: PROCESSING to PACKED. */
    @Transactional
    public OrderView pack(String number) {
        return step(number, "PROCESSING", "PACKED", "Packed", "order.pack", "Start picking the order before packing it.");
    }

    /** A pickup order is at the store counter: PACKED to READY_FOR_PICKUP, and the customer is told. */
    @Transactional
    public OrderView ready(String number) {
        Head h = head(number);
        if (!"PICKUP".equals(h.delivery())) {
            throw state("Only pickup orders can be marked ready for pickup.");
        }
        OrderView view = step(number, "PACKED", "READY_FOR_PICKUP", "Ready for pickup", "order.ready",
                "Pack the order before marking it ready.");
        Store store = view.pickupStore();
        Lang l = h.lang();
        outbox.enqueueEmail(h.email(), new EmailContent(
                l.t("Order " + h.number() + " is ready for pickup", "La commande " + h.number() + " est prête à ramasser"),
                EmailContent.hi(l, h.firstName()),
                List.of(l.t("Good news: order " + h.number() + " is ready to collect at " + store.name() + ", " + store.city() + ".",
                                "Bonne nouvelle : la commande " + h.number() + " est prête à ramasser à " + store.name() + ", "
                                + store.city() + "."),
                        l.t("Bring your order number. We'll check the name on the order before handing it over.",
                                "Apportez votre numéro de commande. Nous vérifierons le nom inscrit sur la commande avant de vous la remettre.")),
                OrderService.viewOrder(l), orderLink(h), OrderService.questions(l), l));
        notifyOwner(h, l.t("Order " + h.number() + " is ready for pickup", "La commande " + h.number() + " est prête à ramasser"),
                l.t("Collect it at " + store.name() + ", " + store.city() + ". Bring your order number.",
                        "Ramassez-la à " + store.name() + ", " + store.city() + ". Apportez votre numéro de commande."));
        return view;
    }

    /** The in-app copy of an order email for the order's account (D99). */
    private void notifyOwner(Head h, String title, String body) {
        notifications.notify(h.userId(), Topic.ORDER, title, body, "/account/orders/" + h.number());
    }

    /** The customer picked it up: READY_FOR_PICKUP to COLLECTED. Staff confirm they checked the name. */
    @Transactional
    public OrderView collect(String number) {
        return step(number, "READY_FOR_PICKUP", "COLLECTED", "Collected at the store", "order.collect",
                "This order isn't ready for pickup.");
    }

    private OrderView step(String number, String from, String to, String note, String action, String refusal) {
        Actor a = actor();
        Head h = head(number);
        requireHandles(a, h);
        OrderRow o = orders.lock(h.id());
        if (!from.equals(o.status())) {
            throw state(refusal);
        }
        orders.moveOrder(o, to, note, a.id());
        audit.record(a.id(), new Change(action, "order", h.number(),
                note + ": " + h.number(), Map.of("status", from), Map.of("status", to)));
        log.info("Order {} moved from {} to {} by staff", h.number(), from, to);
        return view(head(number), a);
    }

    /**
     * Records a box with tracking. Partial boxes keep the order PACKED; when every unit has shipped the order
     * becomes SHIPPED. The customer gets the box's tracking link by email.
     */
    @Transactional
    public OrderView ship(String number, ShipInput in) {
        Actor a = actor();
        Head h = head(number);
        requireManage(a, h);
        OrderRow o = orders.lock(h.id());
        if ("PICKUP".equals(h.delivery())) {
            throw state("Pickup orders are collected at the store, not shipped.");
        }
        if (!"PACKED".equals(o.status())) {
            throw state("Pack the order before shipping it.");
        }
        String url = "OTHER".equals(in.carrier()) ? blank(in.trackingUrl()) : null;
        if ("OTHER".equals(in.carrier()) && url == null) {
            throw invalid("trackingUrl", "Add the carrier's tracking link.");
        }
        Map<Long, Integer> left = unshipped(h.id());
        Map<Long, Integer> box = new LinkedHashMap<>();
        for (LineQuantity line : in.items()) {
            box.merge(line.itemId(), line.quantity(), Integer::sum);
        }
        List<FieldErrorDto> errors = new ArrayList<>();
        int i = 0;
        for (LineQuantity line : in.items()) {
            Integer open = left.get(line.itemId());
            if (open == null) {
                errors.add(new FieldErrorDto("items[" + i + "].itemId", "Invalid", "This item isn't on the order."));
            } else if (box.get(line.itemId()) > open) {
                errors.add(new FieldErrorDto("items[" + i + "].quantity", "TooMany",
                        open == 0 ? "This item has already shipped." : "Only " + open + " left to ship."));
            }
            i++;
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Check the items in this box.", errors);
        }
        String tracking = in.trackingNumber().trim().toUpperCase(Locale.ROOT);
        long shipmentId = shipments.record(h.id(), in.carrier(), tracking, url, box, clock.instant());
        jdbc.sql("UPDATE shipment SET created_by = :u WHERE id = :id").param("u", a.id()).param("id", shipmentId).update();
        boolean complete = unshipped(h.id()).values().stream().allMatch(q -> q == 0);
        String carrier = carriers.displayName(in.carrier());
        if (complete) {
            orders.moveOrder(o, "SHIPPED", "Shipped with " + carrier + " (" + tracking + ")", a.id());
        }
        audit.record(a.id(), new Change("order.ship", "order", h.number(),
                "Shipped " + box.values().stream().mapToInt(Integer::intValue).sum() + " unit(s) of " + h.number()
                        + " with " + carrier, null, Map.of("carrier", in.carrier(), "tracking", tracking,
                        "complete", complete)));
        String link = "OTHER".equals(in.carrier()) ? url : carriers.trackingUrl(in.carrier(), tracking);
        int ordered = jdbc.sql("SELECT COALESCE(SUM(quantity - cancelled_quantity), 0) FROM order_item WHERE order_id = :o")
                .param("o", h.id()).query(Integer.class).single();
        boolean firstBox = left.values().stream().mapToInt(Integer::intValue).sum() == ordered;
        Lang l = h.lang();
        List<String> paragraphs = new ArrayList<>();
        paragraphs.add(complete && firstBox
                ? l.t("Order " + h.number() + " is on its way.", "La commande " + h.number() + " est en route.")
                : complete
                ? l.t("The last part of order " + h.number() + " is on its way.",
                        "La dernière partie de la commande " + h.number() + " est en route.")
                : l.t("Part of order " + h.number() + " is on its way. The rest will follow in another box.",
                        "Une partie de la commande " + h.number() + " est en route. Le reste suivra dans une autre boîte."));
        for (ShipmentItem item : shipmentItems(shipmentId)) {
            paragraphs.add(item.quantity() + " × " + item.productName() + l.t(", size ", ", pointure ") + item.sizeLabel());
        }
        String trackingLine = l.t(carrier + " tracking number: " + tracking, "Numéro de suivi " + carrier + " : " + tracking);
        paragraphs.add(trackingLine);
        outbox.enqueueEmail(h.email(), new EmailContent(
                l.t("Order " + h.number() + " has shipped", "La commande " + h.number() + " a été expédiée"),
                EmailContent.hi(l, h.firstName()), paragraphs,
                link == null ? OrderService.viewOrder(l) : l.t("Track your package", "Suivre votre colis"),
                link == null ? orderLink(h) : link,
                l.t("Tracking can take a few hours to show the first scan.",
                        "Le suivi peut prendre quelques heures avant d’afficher le premier balayage."), l));
        notifyOwner(h, l.t("Order " + h.number() + " has shipped", "La commande " + h.number() + " a été expédiée"),
                paragraphs.get(0) + " " + trackingLine);
        log.info("Order {}: box {} shipped ({})", h.number(), shipmentId, complete ? "complete" : "partial");
        return view(head(number), a);
    }

    /** The carrier's progress for one box. The order follows: out for delivery, then delivered once every box is. */
    @Transactional
    public OrderView shipmentStatus(String number, long shipmentId, String status) {
        Actor a = actor();
        Head h = head(number);
        requireManage(a, h);
        OrderRow o = orders.lock(h.id());
        String current = jdbc.sql("SELECT status FROM shipment WHERE id = :id AND order_id = :o FOR UPDATE")
                .param("id", shipmentId).param("o", h.id()).query(String.class).optional()
                .orElseThrow(() -> ApiException.notFound("Shipment"));
        if ("DELIVERED".equals(current) || ("OUT_FOR_DELIVERY".equals(status) && !"SHIPPED".equals(current))) {
            throw state("This box is already " + ("DELIVERED".equals(current) ? "delivered." : "out for delivery."));
        }
        if ("OUT_FOR_DELIVERY".equals(status)) {
            shipments.outForDelivery(shipmentId);
            if ("SHIPPED".equals(o.status())) {
                orders.moveOrder(o, "OUT_FOR_DELIVERY", "Out for delivery", a.id());
            }
        } else {
            shipments.delivered(shipmentId, clock.instant());
            boolean allDelivered = jdbc.sql("SELECT bool_and(status = 'DELIVERED') FROM shipment WHERE order_id = :o")
                    .param("o", h.id()).query(Boolean.class).single();
            if (allDelivered && Set.of("SHIPPED", "OUT_FOR_DELIVERY").contains(o.status())) {
                orders.moveOrder(o, "DELIVERED", "Delivered", a.id());
                Lang l = h.lang();
                outbox.enqueueEmail(h.email(), new EmailContent(
                        l.t("Order " + h.number() + " was delivered", "La commande " + h.number() + " a été livrée"),
                        EmailContent.hi(l, h.firstName()),
                        List.of(l.t("The carrier says order " + h.number() + " was delivered. Enjoy your new pair.",
                                        "Le transporteur indique que la commande " + h.number() + " a été livrée. Profitez de votre nouvelle paire."),
                                l.t("If anything is missing or not right, reply to this email and we'll sort it out.",
                                        "S’il manque quelque chose ou si un article ne convient pas, répondez à ce courriel et nous réglerons la situation.")),
                        OrderService.viewOrder(l), orderLink(h), null, l));
                notifyOwner(h, l.t("Order " + h.number() + " was delivered", "La commande " + h.number() + " a été livrée"),
                        l.t("Enjoy your new pair.", "Profitez de votre nouvelle paire."));
            }
        }
        audit.record(a.id(), new Change("order.shipment", "order", h.number(),
                "Box " + shipmentId + " of " + h.number() + ": " + status.replace('_', ' ').toLowerCase(Locale.ROOT),
                Map.of("status", current), Map.of("status", status)));
        return view(head(number), a);
    }

    /** Cancels before packing, with the reason the customer will read. Paid orders are refunded in full. */
    @Transactional
    public OrderView cancel(String number, CancelInput in) {
        Actor a = actor();
        Head h = head(number);
        requireManage(a, h);
        orders.cancel(h.id(), a.id(), in.reason().trim());
        audit.record(a.id(), new Change("order.cancel", "order", h.number(), "Cancelled " + h.number() + ": "
                + in.reason().trim(), Map.of("status", h.status()), Map.of("status", "CANCELLED")));
        return view(head(number), a);
    }

    /**
     * Refunds part or all of what is left (owner's choice). The money goes back through the outbox; stock
     * does not change (items coming back are returns, Phase 11). The customer gets an email.
     */
    @Transactional
    public OrderView refund(String number, RefundInput in) {
        Actor a = actor();
        Head h = head(number);
        if (!a.refund()) {
            throw new ApiException(ErrorCode.ACCESS_DENIED, "You do not have permission to do this.");
        }
        OrderRow o = orders.lock(h.id());
        BigDecimal amount = in.amount().setScale(2, java.math.RoundingMode.UNNECESSARY);
        BigDecimal before = o.total().subtract(orders.remaining(h.id()));
        if (in.refundedSoFar().compareTo(before) != 0) {
            throw new ApiException(ErrorCode.STALE_VERSION, OrderService.money(before) + " has been refunded on this order by now. "
                    + "Close this and check the order's refunds before you refund more.");
        }
        Map<Long, Integer> ordered = jdbc.sql("SELECT id, quantity - cancelled_quantity AS quantity FROM order_item WHERE order_id = :o")
                .param("o", h.id())
                .query((rs, n) -> Map.entry(rs.getLong("id"), rs.getInt("quantity"))).list().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        Map<Long, Integer> lines = new LinkedHashMap<>();
        if (in.items() != null) {
            for (LineQuantity line : in.items()) {
                lines.merge(line.itemId(), line.quantity(), Integer::sum);
            }
            for (var e : lines.entrySet()) {
                Integer max = ordered.get(e.getKey());
                if (max == null || e.getValue() > max) {
                    throw invalid("items", "Choose items and quantities that are still on this order.");
                }
            }
        }
        OrderService.RefundDone done = orders.issueRefund(o, amount, in.reason(), blank(in.note()),
                RefundMath.split(orders.charged(h.id()), lines, amount), a.id());
        String text = "Refund of " + OrderService.money(amount) + " (" + OrderService.REFUND_REASONS.get(in.reason()) + ")";
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("amount", amount);
        after.put("giftCardAmount", done.giftPart());
        after.put("reason", in.reason());
        after.put("refundedTotal", before.add(amount));
        audit.record(a.id(), new Change("order.refund", "order", h.number(), text + " on " + h.number(),
                Map.of("paymentStatus", o.paymentStatus()), after));
        Lang l = h.lang();
        String where = orders.refundDestination(l, h.id(), done.cardPart(), done.giftPart());
        outbox.enqueueEmail(h.email(), new EmailContent(
                l.t("We've refunded " + l.money(amount) + " on order " + h.number(),
                        "Nous avons remboursé " + l.money(amount) + " sur la commande " + h.number()),
                EmailContent.hi(l, h.firstName()),
                List.of(l.t("We've refunded " + l.money(amount) + " on order " + h.number() + where + ".",
                                "Nous avons remboursé " + l.money(amount) + " sur la commande " + h.number() + where + "."),
                        done.cardPart().signum() > 0
                                ? l.t("Card refunds can take 5 to 10 business days to appear on your statement.",
                                        "Les remboursements sur carte peuvent prendre de 5 à 10 jours ouvrables à paraître sur votre relevé.")
                                : l.t("The amount is back on your gift card now.", "Le montant est déjà de retour sur votre carte-cadeau.")),
                OrderService.viewOrder(l), orderLink(h), OrderService.questions(l), l));
        notifyOwner(h, l.t("Refund on order " + h.number(), "Remboursement sur la commande " + h.number()),
                l.t("We've refunded " + l.money(amount) + ".", "Nous avons remboursé " + l.money(amount) + "."));
        return view(head(number), a);
    }

    /**
     * Cancels single units before packing (D41 follow-up): they go back in stock and what was paid for them is
     * refunded automatically, like a whole-order cancel. Cancelling every unit left cancels the order.
     */
    @Transactional
    public OrderView cancelItems(String number, OrderAdminApi.CancelItemsInput in) {
        Actor a = actor();
        Head h = head(number);
        requireManage(a, h);
        Map<Long, Integer> units = new LinkedHashMap<>();
        for (LineQuantity line : in.items()) {
            units.merge(line.itemId(), line.quantity(), Integer::sum);
        }
        BigDecimal refunded = orders.cancelItems(h.id(), units, in.reason().trim(), a.id());
        int count = units.values().stream().mapToInt(Integer::intValue).sum();
        audit.record(a.id(), new Change("order.cancel-items", "order", h.number(), "Cancelled " + count + " unit(s) of "
                + h.number() + ": " + in.reason().trim(), null, Map.of("units", units.toString(), "refunded", refunded)));
        return view(head(number), a);
    }

    /** The outbox task that sends refund {@code r} to the provider: its own, or the whole payment on a cancel. */
    private static final String REFUND_TASK = """
            ((m.kind = 'REFUND' AND m.recipient = r.id::TEXT)
             OR (m.kind = 'PAYMENT_REFUND' AND r.reason = 'CANCELLED' AND m.recipient = r.payment_ref))""";

    /** Sends a refund again after the outbox gave up on it (D143). One still being tried, or held after a restore, is refused. */
    @Transactional
    public OrderView retryRefund(String number, long refundId) {
        Actor a = actor();
        Head h = head(number);
        if (!a.refund()) {
            throw new ApiException(ErrorCode.ACCESS_DENIED, "You do not have permission to do this.");
        }
        orders.lock(h.id());
        int again = jdbc.sql("""
                        UPDATE outbox_message m SET status = 'PENDING', attempts = 0, next_attempt_at = :now, claimed_until = NULL
                        FROM refund r WHERE r.id = :r AND r.order_id = :o AND r.status = 'PENDING' AND m.status = 'FAILED' AND %s
                        """.formatted(REFUND_TASK))
                .param("now", Timestamp.from(clock.instant())).param("r", refundId).param("o", h.id()).update();
        if (again == 0) {
            throw new ApiException(ErrorCode.ORDER_STATE, "This refund has not failed, so there is nothing to send again.");
        }
        audit.record(a.id(), new Change("order.refund-retry", "order", h.number(), "Sent a failed refund on " + h.number() + " again",
                null, Map.of("refundId", refundId)));
        return view(head(number), a);
    }

    /** The provider accepted a staff refund (outbox task). Safe to repeat. */
    @Transactional
    public void refundCompleted(long refundId) {
        jdbc.sql("UPDATE refund SET status = 'SUCCEEDED', completed_at = :now WHERE id = :id AND status = 'PENDING'")
                .param("id", refundId).param("now", Timestamp.from(clock.instant())).update();
        jdbc.sql("""
                        UPDATE payment SET status = 'REFUNDED', updated_at = now() WHERE status = 'REFUND_PENDING'
                          AND provider_ref = (SELECT payment_ref FROM refund WHERE id = :id AND reason = 'CANCELLED')
                        """).param("id", refundId).update();
    }

    /** {@code amount}: the card part only (what the provider refunds). */
    record PendingRefund(String paymentRef, BigDecimal amount, String status) {
    }

    @Transactional(readOnly = true)
    public java.util.Optional<PendingRefund> pendingRefund(long refundId) {
        return jdbc.sql("SELECT payment_ref, amount - gift_card_amount AS amount, status FROM refund WHERE id = :id").param("id", refundId)
                .query((rs, n) -> new PendingRefund(rs.getString("payment_ref"), rs.getBigDecimal("amount"),
                        rs.getString("status")))
                .optional();
    }

    /** An internal note. Customers never see notes. */
    @Transactional
    public OrderView note(String number, NoteInput in) {
        Actor a = actor();
        Head h = head(number);
        if (!a.sees(h)) {
            throw ApiException.notFound("Order");
        }
        jdbc.sql("INSERT INTO order_note (order_id, body, author_id) VALUES (:o, :b, :a)")
                .param("o", h.id()).param("b", in.body().trim()).param("a", a.id()).update();
        return view(h, a);
    }

    // --- reading helpers ------------------------------------------------------------------------

    Head head(String number) {
        return jdbc.sql("""
                        SELECT id, order_number, status, payment_status, delivery_method, pickup_location_id, user_id,
                               email, first_name, locale FROM customer_order WHERE order_number = :n
                        """)
                .param("n", number.trim().toUpperCase(Locale.ROOT))
                .query((rs, n) -> new Head(rs.getLong("id"), rs.getString("order_number"), rs.getString("status"),
                        rs.getString("payment_status"), rs.getString("delivery_method"),
                        (Long) rs.getObject("pickup_location_id"), (Long) rs.getObject("user_id"),
                        rs.getString("email"), rs.getString("first_name"), Lang.of(rs.getString("locale"))))
                .optional().orElseThrow(() -> ApiException.notFound("Order"));
    }

    private OrderView view(Head h, Actor a) {
        long id = h.id();
        List<Item> items = jdbc.sql("""
                        SELECT oi.id, oi.sku, oi.product_name, oi.brand_name, oi.colourway, oi.size_label, oi.quantity,
                               oi.unit_price, oi.discount, oi.line_total, oi.cancelled_quantity,
                               (SELECT COALESCE(SUM(si.quantity), 0) FROM shipment_item si WHERE si.order_item_id = oi.id) AS shipped
                        FROM order_item oi WHERE oi.order_id = :id ORDER BY oi.id
                        """)
                .param("id", id)
                .query((rs, n) -> new Item(rs.getLong("id"), rs.getString("sku"), rs.getString("product_name"),
                        rs.getString("brand_name"), rs.getString("colourway"), rs.getString("size_label"),
                        rs.getInt("quantity"), rs.getInt("shipped"), rs.getBigDecimal("unit_price"),
                        rs.getBigDecimal("discount"), rs.getBigDecimal("line_total"), rs.getInt("cancelled_quantity")))
                .list();
        List<TaxView> taxes = jdbc.sql("""
                        SELECT tax_type, rate, amount FROM order_tax WHERE order_id = :id
                        ORDER BY CASE tax_type WHEN 'GST' THEN 1 WHEN 'HST' THEN 2 ELSE 3 END
                        """)
                .param("id", id)
                .query((rs, n) -> new TaxView(rs.getString("tax_type"), rs.getBigDecimal("rate"), rs.getBigDecimal("amount")))
                .list();
        List<Shipment> boxes = jdbc.sql("""
                        SELECT s.id, s.carrier, s.tracking_number, s.tracking_url, s.status, s.shipped_at, s.delivered_at,
                               u.first_name || ' ' || u.last_name AS by
                        FROM shipment s LEFT JOIN app_user u ON u.id = s.created_by WHERE s.order_id = :id
                        ORDER BY s.shipped_at, s.id
                        """)
                .param("id", id)
                .query((rs, n) -> {
                    String carrier = rs.getString("carrier");
                    String tracking = rs.getString("tracking_number");
                    Timestamp delivered = rs.getTimestamp("delivered_at");
                    return new Shipment(rs.getLong("id"), carrier, carriers.displayName(carrier), tracking,
                            "OTHER".equals(carrier) ? rs.getString("tracking_url") : carriers.trackingUrl(carrier, tracking),
                            rs.getString("status"), rs.getTimestamp("shipped_at").toInstant(),
                            delivered == null ? null : delivered.toInstant(), rs.getString("by"), shipmentItems(rs.getLong("id")));
                })
                .list();
        List<Refund> refunds = jdbc.sql("""
                        SELECT r.id, r.amount, r.gift_card_amount, r.reason, r.note, r.created_at,
                               CASE WHEN r.status = 'PENDING' AND EXISTS (SELECT 1 FROM outbox_message m
                                    WHERE m.status = 'FAILED' AND %s) THEN 'FAILED' ELSE r.status END AS status,
                               u.first_name || ' ' || u.last_name AS by
                        FROM refund r LEFT JOIN app_user u ON u.id = r.created_by WHERE r.order_id = :id ORDER BY r.created_at, r.id
                        """.formatted(REFUND_TASK))
                .param("id", id)
                .query((rs, n) -> new Refund(rs.getLong("id"), rs.getBigDecimal("amount"), rs.getBigDecimal("gift_card_amount"),
                        rs.getString("reason"),
                        rs.getString("note"), rs.getString("status"), rs.getTimestamp("created_at").toInstant(), rs.getString("by")))
                .list();
        List<Note> notes = jdbc.sql("""
                        SELECT n.id, n.body, n.created_at, u.first_name || ' ' || u.last_name AS author
                        FROM order_note n LEFT JOIN app_user u ON u.id = n.author_id WHERE n.order_id = :id
                        ORDER BY n.created_at DESC, n.id DESC
                        """)
                .param("id", id)
                .query((rs, n) -> new Note(rs.getLong("id"), rs.getString("body"), rs.getString("author"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
        List<Event> history = jdbc.sql("""
                        SELECT h.field, h.from_status, h.to_status, h.note, h.created_at, u.first_name || ' ' || u.last_name AS by
                        FROM order_status_history h LEFT JOIN app_user u ON u.id = h.user_id WHERE h.order_id = :id
                        ORDER BY h.created_at, h.id
                        """)
                .param("id", id)
                .query((rs, n) -> new Event(rs.getString("field"), rs.getString("from_status"), rs.getString("to_status"),
                        rs.getString("note"), rs.getString("by"), rs.getTimestamp("created_at").toInstant()))
                .list();
        int unitsLeft = items.stream().mapToInt(i -> i.quantity() - i.cancelledQuantity() - i.shipped()).sum();
        int unitsOpen = items.stream().mapToInt(i -> i.quantity() - i.cancelledQuantity()).sum();
        return jdbc.sql("""
                        SELECT o.*, l.id AS store_id, l.name AS store_name, l.city AS store_city,
                               p.phone AS profile_phone, g.last4 AS gift_last4, x.return_number AS exchange_for,
                               (SELECT CASE WHEN COUNT(*) FILTER (WHERE t.kind = 'EARN') = 0 THEN NULL ELSE SUM(t.points)::INT END
                                FROM loyalty_transaction t WHERE t.order_id = o.id AND t.kind IN ('EARN', 'EARN_REVERSAL')) AS points_earned
                        FROM customer_order o
                        LEFT JOIN return_request x ON x.id = o.exchange_return_id
                        LEFT JOIN location l ON l.id = o.pickup_location_id
                        LEFT JOIN gift_card g ON g.id = o.gift_card_id
                        LEFT JOIN customer_profile p ON p.user_id = o.user_id
                        WHERE o.id = :id
                        """)
                .param("id", id)
                .query((rs, n) -> {
                    String status = rs.getString("status");
                    String payment = rs.getString("payment_status");
                    boolean pickup = "PICKUP".equals(h.delivery());
                    boolean handles = a.handles(h);
                    BigDecimal refundable = rs.getBigDecimal("total").subtract(rs.getBigDecimal("refunded_total"));
                    boolean held = rs.getBoolean("held_for_return");
                    boolean exchange = rs.getString("exchange_for") != null;
                    Actions actions = new Actions(
                            handles && "CONFIRMED".equals(status) && !held,
                            handles && "PROCESSING".equals(status),
                            a.manage() && !pickup && "PACKED".equals(status) && unitsLeft > 0,
                            a.manage() && boxes.stream().anyMatch(b -> !"DELIVERED".equals(b.status())),
                            handles && pickup && "PACKED".equals(status),
                            handles && "READY_FOR_PICKUP".equals(status),
                            a.manage() && OrderService.CANCELLABLE.contains(status) && !exchange,
                            a.refund() && Set.of("PAID", "PARTIALLY_REFUNDED").contains(payment)
                                    && refundable.signum() > 0,
                            true,
                            a.manage() && Set.of("CONFIRMED", "PROCESSING").contains(status) && !exchange && unitsOpen > 1);
                    Timestamp paid = rs.getTimestamp("paid_at");
                    Long storeId = (Long) rs.getObject("store_id");
                    return new OrderView(rs.getString("order_number"), status, payment, h.delivery(),
                            new Customer((Long) rs.getObject("user_id"), rs.getString("first_name"),
                                    rs.getString("last_name"), rs.getString("email"),
                                    rs.getString("phone") != null ? rs.getString("phone") : rs.getString("profile_phone")),
                            address(rs), storeId == null ? null : new Store(storeId, rs.getString("store_name"),
                            rs.getString("store_city")),
                            items, rs.getBigDecimal("subtotal"), rs.getBigDecimal("discount"), rs.getString("coupon_code"),
                            rs.getString("promotion_name"), rs.getBigDecimal("promotion_discount"),
                            rs.getBigDecimal("shipping"), taxes, rs.getBigDecimal("tax"), rs.getBigDecimal("total"),
                            rs.getString("gift_last4"), rs.getBigDecimal("gift_card_amount"),
                            rs.getBigDecimal("refunded_total"), refundable, rs.getString("currency"),
                            rs.getTimestamp("created_at").toInstant(), paid == null ? null : paid.toInstant(), boxes,
                            refunds, notes, history, actions, rs.getString("exchange_for"), held,
                            rs.getInt("reward_points"), rs.getBigDecimal("reward_discount"), (Integer) rs.getObject("points_earned"));
                })
                .single();
    }

    private static List<String> address(ResultSet rs) throws SQLException {
        List<String> lines = new ArrayList<>();
        if (rs.getString("ship_line1") != null) {
            lines.add(rs.getString("first_name") + " " + rs.getString("last_name"));
            lines.add(rs.getString("ship_line1"));
            String line2 = rs.getString("ship_line2");
            if (line2 != null && !line2.isBlank()) {
                lines.add(line2);
            }
            lines.add(rs.getString("ship_city") + ", " + rs.getString("ship_province") + " " + rs.getString("ship_postal_code"));
        }
        return lines;
    }

    private List<ShipmentItem> shipmentItems(long shipmentId) {
        return jdbc.sql("""
                        SELECT oi.id, oi.sku, oi.product_name, oi.size_label, si.quantity FROM shipment_item si
                        JOIN order_item oi ON oi.id = si.order_item_id WHERE si.shipment_id = :s ORDER BY oi.id
                        """)
                .param("s", shipmentId)
                .query((rs, n) -> new ShipmentItem(rs.getLong("id"), rs.getString("sku"), rs.getString("product_name"),
                        rs.getString("size_label"), rs.getInt("quantity")))
                .list();
    }

    /** Units of each order item not yet in a box. */
    private Map<Long, Integer> unshipped(long orderId) {
        Map<Long, Integer> left = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT oi.id, oi.quantity - oi.cancelled_quantity - COALESCE((SELECT SUM(si.quantity) FROM shipment_item si
                            WHERE si.order_item_id = oi.id), 0) AS open
                        FROM order_item oi WHERE oi.order_id = :o ORDER BY oi.id
                        """)
                .param("o", orderId)
                .query((rs, n) -> Map.entry(rs.getLong("id"), rs.getInt("open"))).list()
                .forEach(e -> left.put(e.getKey(), e.getValue()));
        return left;
    }

    private String orderLink(Head h) {
        return mail.link(h.lang(), h.userId() == null ? "/track-order" : "/account/orders/" + h.number());
    }

    private static void requireHandles(Actor a, Head h) {
        if (!a.sees(h)) {
            throw ApiException.notFound("Order");
        }
        if (!a.handles(h)) {
            throw new ApiException(ErrorCode.ACCESS_DENIED, "You do not have permission to do this.");
        }
    }

    private static void requireManage(Actor a, Head h) {
        if (!a.sees(h)) {
            throw ApiException.notFound("Order");
        }
        if (!a.manage()) {
            throw new ApiException(ErrorCode.ACCESS_DENIED, "You do not have permission to do this.");
        }
    }

    private static ApiException state(String message) {
        return new ApiException(ErrorCode.ORDER_STATE, message);
    }

    static ApiException invalid(String field, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "Check the highlighted fields.",
                List.of(new FieldErrorDto(field, "Invalid", message)));
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
