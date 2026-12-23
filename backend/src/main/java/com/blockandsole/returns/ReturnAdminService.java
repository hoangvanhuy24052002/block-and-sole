package com.blockandsole.returns;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.auth.CurrentUser;
import com.blockandsole.auth.StaffScope;
import com.blockandsole.inventory.StockLedger;
import com.blockandsole.notification.EmailContent;
import com.blockandsole.notification.OutboxService;
import com.blockandsole.order.OrderService;
import com.blockandsole.order.OrderService.ExchangeLine;
import com.blockandsole.order.OrderService.RefundDone;
import com.blockandsole.order.RefundMath;
import com.blockandsole.returns.ReturnApi.Actions;
import com.blockandsole.returns.ReturnApi.AdminEvent;
import com.blockandsole.returns.ReturnApi.AdminItem;
import com.blockandsole.returns.ReturnApi.AdminPage;
import com.blockandsole.returns.ReturnApi.AdminRow;
import com.blockandsole.returns.ReturnApi.AdminView;
import com.blockandsole.returns.ReturnApi.Counts;
import com.blockandsole.returns.ReturnApi.Inspection;
import com.blockandsole.returns.ReturnApi.ItemRefund;
import com.blockandsole.returns.ReturnApi.Location;
import com.blockandsole.returns.ReturnApi.ReceiveInput;
import com.blockandsole.returns.ReturnApi.RefundInput;
import com.blockandsole.returns.ReturnApi.RejectInput;
import com.blockandsole.settings.SettingService;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.i18n.Lang;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Returns for staff (spec section 15): approve or reject, receive and inspect (sellable units go back in stock
 * with movement RETURNED; units not fit to sell never become sellable stock), then refund what was paid per
 * item and complete. An exchange holds the new size on approval in a free replacement order, which is released
 * once the returned pair arrives.
 * <ul>
 *   <li>{@code returns.manage} does every step but the refund; {@code refund.issue} refunds.</li>
 *   <li>{@code returns.receive} without {@code returns.manage} (store staff) sees approved drop-off returns and
 *       receives them at the assigned store only.</li>
 * </ul>
 */
@Service
public class ReturnAdminService {

    private static final Logger log = LoggerFactory.getLogger(ReturnAdminService.class);
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

    private final JdbcClient jdbc;
    private final ReturnService returns;
    private final OrderService orders;
    private final StockLedger ledger;
    private final OutboxService outbox;
    private final SettingService settings;
    private final AuditService audit;
    private final StaffScope scope;
    private final Clock clock;

    ReturnAdminService(JdbcClient jdbc, ReturnService returns, OrderService orders, StockLedger ledger, OutboxService outbox,
                       SettingService settings, AuditService audit, StaffScope scope, Clock clock) {
        this.jdbc = jdbc;
        this.returns = returns;
        this.orders = orders;
        this.ledger = ledger;
        this.outbox = outbox;
        this.settings = settings;
        this.audit = audit;
        this.scope = scope;
        this.clock = clock;
    }

    /** Who is acting. {@code store}: the assigned store of store staff (receive only). */
    record Actor(long id, boolean manage, boolean receive, boolean refund, Long store) {

        boolean sees(Head h) {
            return manage || (receive && store != null && "STORE".equals(h.method())
                    && ("APPROVED".equals(h.status()) || store.equals(h.receivedLocationId())));
        }
    }

    Actor actor() {
        long id = CurrentUser.id();
        boolean manage = CurrentUser.has("returns.manage");
        boolean receive = CurrentUser.has("returns.receive");
        return new Actor(id, manage, receive, CurrentUser.has("refund.issue"),
                !manage && receive ? scope.assignedStore(id).orElse(null) : null);
    }

    record Head(long id, String number, long orderId, Long userId, String type, String method, String reason, String status,
                Long receivedLocationId, Long replacementOrderId, String email, String firstName, String orderNumber,
                Lang lang) {
    }

    Head head(String number) {
        return jdbc.sql("""
                        SELECT r.id, r.return_number, r.order_id, r.user_id, r.type, r.method, r.reason, r.status,
                               r.received_location_id, r.replacement_order_id, o.email, o.first_name, o.order_number, o.locale
                        FROM return_request r JOIN customer_order o ON o.id = r.order_id WHERE r.return_number = :n
                        """)
                .param("n", number.trim().toUpperCase(Locale.ROOT))
                .query((rs, n) -> new Head(rs.getLong("id"), rs.getString("return_number"), rs.getLong("order_id"),
                        (Long) rs.getObject("user_id"), rs.getString("type"), rs.getString("method"), rs.getString("reason"),
                        rs.getString("status"), (Long) rs.getObject("received_location_id"),
                        (Long) rs.getObject("replacement_order_id"), rs.getString("email"), rs.getString("first_name"),
                        rs.getString("order_number"), Lang.of(rs.getString("locale"))))
                .optional().orElseThrow(() -> ApiException.notFound("Return"));
    }

    // --- list -------------------------------------------------------------------------------------

    private static final Set<String> STATUSES = Set.of("REQUESTED", "APPROVED", "RECEIVED", "COMPLETED", "REJECTED");

    @Transactional(readOnly = true)
    public AdminPage list(String status, String q, int page, int pageSize) {
        Actor a = actor();
        int p = Math.max(1, page);
        int size = Math.min(Math.max(1, pageSize), 100);
        StringBuilder where = new StringBuilder("TRUE");
        Map<String, Object> params = new LinkedHashMap<>();
        String s = blank(status);
        if (s != null) {
            if (!STATUSES.contains(s)) {
                throw invalid("status", "Unknown status.");
            }
            where.append(" AND r.status = :status");
            params.put("status", s);
        }
        if (!a.manage()) {
            where.append(" AND r.method = 'STORE' AND (r.status = 'APPROVED' OR r.received_location_id = :own)");
            params.put("own", a.store() == null ? -1L : a.store());
        }
        String text = blank(q);
        if (text != null) {
            where.append(" AND (r.return_number ILIKE :q OR o.order_number ILIKE :q OR o.email ILIKE :q"
                    + " OR (o.first_name || ' ' || o.last_name) ILIKE :q)");
            params.put("q", "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        }
        String order = s != null && Set.of("REQUESTED", "APPROVED", "RECEIVED").contains(s)
                ? "r.created_at, r.id" : "r.created_at DESC, r.id DESC";
        var select = jdbc.sql("""
                SELECT r.return_number, o.order_number, r.type, r.method, r.status, r.reason, o.first_name, o.last_name,
                       o.email, o.user_id, r.refund_amount, r.created_at,
                       (SELECT sum(quantity) FROM return_item WHERE return_id = r.id) AS units
                FROM return_request r JOIN customer_order o ON o.id = r.order_id
                WHERE %s ORDER BY %s LIMIT :limit OFFSET :offset
                """.formatted(where, order));
        var count = jdbc.sql("SELECT count(*) FROM return_request r JOIN customer_order o ON o.id = r.order_id WHERE " + where);
        for (var e : params.entrySet()) {
            select = select.param(e.getKey(), e.getValue());
            count = count.param(e.getKey(), e.getValue());
        }
        List<AdminRow> rows = select.param("limit", size).param("offset", (p - 1L) * size)
                .query((rs, n) -> new AdminRow(rs.getString("return_number"), rs.getString("order_number"), rs.getString("type"),
                        rs.getString("method"), rs.getString("status"), rs.getString("reason"),
                        rs.getString("first_name") + " " + rs.getString("last_name"), rs.getString("email"),
                        rs.getObject("user_id") == null, rs.getInt("units"), rs.getBigDecimal("refund_amount"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
        return new AdminPage(rows, p, size, count.query(Long.class).single());
    }

    @Transactional(readOnly = true)
    public Counts counts() {
        Actor a = actor();
        String limit = a.manage() ? "" : " WHERE method = 'STORE' AND (status = 'APPROVED' OR received_location_id = :own)";
        return jdbc.sql("""
                        SELECT count(*) FILTER (WHERE status = 'REQUESTED') AS requested,
                               count(*) FILTER (WHERE status = 'APPROVED') AS approved,
                               count(*) FILTER (WHERE status = 'RECEIVED') AS received,
                               count(*) FILTER (WHERE status = 'COMPLETED') AS completed,
                               count(*) FILTER (WHERE status = 'REJECTED') AS rejected
                        FROM return_request""" + limit)
                .param("own", a.store() == null ? -1L : a.store())
                .query((rs, n) -> new Counts(rs.getLong("requested"), rs.getLong("approved"), rs.getLong("received"),
                        rs.getLong("completed"), rs.getLong("rejected")))
                .single();
    }

    // --- one return -------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public AdminView get(String number) {
        Actor a = actor();
        Head h = head(number);
        if (!a.sees(h)) {
            throw ApiException.notFound("Return");
        }
        return view(h, a);
    }

    /** Requested → approved. An exchange takes its new sizes out of stock now, in a free replacement order. */
    @Transactional
    public AdminView approve(String number) {
        Actor a = actor();
        Head h = lockHead(number, a, true);
        move(h, "REQUESTED", "APPROVED", "This return isn't waiting for a decision.", null, a.id());
        jdbc.sql("UPDATE return_request SET approved_at = :now WHERE id = :id")
                .param("now", Timestamp.from(clock.instant())).param("id", h.id()).update();
        String replacement = null;
        if ("EXCHANGE".equals(h.type())) {
            List<ExchangeLine> lines = jdbc.sql("""
                            SELECT order_item_id, exchange_variant_id, quantity FROM return_item WHERE return_id = :r ORDER BY id
                            """)
                    .param("r", h.id())
                    .query((rs, n) -> new ExchangeLine(rs.getLong("order_item_id"), rs.getLong("exchange_variant_id"),
                            rs.getInt("quantity")))
                    .list();
            long orderId;
            try {
                orderId = orders.placeExchange(h.orderId(), h.id(), h.number(), lines);
            } catch (ApiException e) {
                if (e.code() == ErrorCode.OUT_OF_STOCK) {
                    throw new ApiException(ErrorCode.OUT_OF_STOCK,
                            "A size the customer asked for is sold out now. Reject the exchange and suggest a refund instead.");
                }
                throw e;
            }
            jdbc.sql("UPDATE return_request SET replacement_order_id = :o WHERE id = :id")
                    .param("o", orderId).param("id", h.id()).update();
            replacement = orders.number(orderId);
        }
        audit.record(a.id(), new Change("return.approve", "return", h.number(), "Approved " + h.number()
                + (replacement == null ? "" : " (replacement " + replacement + ")"),
                Map.of("status", "REQUESTED"), Map.of("status", "APPROVED")));
        Lang l = h.lang();
        boolean exchange = "EXCHANGE".equals(h.type());
        List<String> paragraphs = new ArrayList<>();
        paragraphs.add(l.t("Good news: your " + (exchange ? "exchange" : "return") + " " + h.number()
                        + " for order " + h.orderNumber() + " is approved.",
                "Bonne nouvelle : votre " + (exchange ? "échange " : "retour ") + h.number()
                        + " pour la commande " + h.orderNumber() + " est approuvé."));
        if ("STORE".equals(h.method())) {
            paragraphs.add(l.t("Bring the items, unworn and in their box, to any Block & Sole store with your return number "
                            + h.number() + ". There's no charge.",
                    "Apportez les articles non portés, dans leur boîte, dans n’importe quel magasin Block & Sole avec votre "
                            + "numéro de retour " + h.number() + ". C’est gratuit."));
        } else {
            Optional<String> address = settings.text("store.address");
            paragraphs.add(l.t("Pack the items, unworn and in their box, and write " + h.number() + " on the parcel. "
                            + address.map(s -> "Send it to: " + s + ".").orElse("Reply to this email and we'll send you the return address.")
                            + " Return postage is yours to pay; keep the tracking number.",
                    "Emballez les articles non portés, dans leur boîte, et inscrivez " + h.number() + " sur le colis. "
                            + address.map(s -> "Envoyez-le à : " + s + ".").orElse("Répondez à ce courriel et nous vous enverrons l’adresse de retour.")
                            + " Les frais de retour sont à votre charge; gardez le numéro de suivi."));
        }
        if (replacement != null) {
            paragraphs.add(l.t("We're holding your new size in order " + replacement + " and will send it as soon as your pair reaches us.",
                    "Nous réservons votre nouvelle pointure dans la commande " + replacement
                            + " et l’enverrons dès que votre paire nous parviendra."));
        } else {
            paragraphs.add(l.t("We'll refund you once we've received and checked the items.",
                    "Nous vous rembourserons une fois les articles reçus et vérifiés."));
        }
        outbox.enqueueEmail(h.email(), new EmailContent(
                l.t("Your return " + h.number() + " is approved", "Votre retour " + h.number() + " est approuvé"),
                EmailContent.hi(l, h.firstName()), paragraphs, viewReturn(l), returns.link(l, h.userId(), h.number()),
                questions(l), l));
        log.info("Return {} approved", h.number());
        return view(head(number), a);
    }

    /** Requested (or approved but never sent) → rejected, with the reason the customer reads. */
    @Transactional
    public AdminView reject(String number, RejectInput in) {
        Actor a = actor();
        Head h = lockHead(number, a, true);
        String reason = in.reason().trim();
        if (!ReturnStatuses.mayMove(h.status(), "REJECTED")) {
            throw state("This return can no longer be rejected.");
        }
        move(h, h.status(), "REJECTED", "This return can no longer be rejected.", reason, a.id());
        jdbc.sql("UPDATE return_request SET decision_note = :d WHERE id = :id").param("d", reason).param("id", h.id()).update();
        if (h.replacementOrderId() != null) {
            orders.cancelExchange(h.replacementOrderId(), "Exchange " + h.number() + " rejected", a.id());
        }
        audit.record(a.id(), new Change("return.reject", "return", h.number(), "Rejected " + h.number() + ": " + reason,
                Map.of("status", h.status()), Map.of("status", "REJECTED")));
        Lang l = h.lang();
        outbox.enqueueEmail(h.email(), new EmailContent(
                l.t("About your return " + h.number(), "Au sujet de votre retour " + h.number()),
                EmailContent.hi(l, h.firstName()),
                List.of(l.t("We're sorry: we can't accept return " + h.number() + " for order " + h.orderNumber() + ".",
                                "Nous sommes désolés : nous ne pouvons pas accepter le retour " + h.number()
                                + " pour la commande " + h.orderNumber() + "."),
                        l.t("Reason: ", "Motif : ") + reason,
                        h.replacementOrderId() != null
                                ? l.t("The size we were holding for you has been released.", "La pointure réservée pour vous a été libérée.")
                                : l.t("Nothing has been charged.", "Rien n’a été facturé.")),
                viewReturn(l), returns.link(l, h.userId(), h.number()), questions(l), l));
        log.info("Return {} rejected", h.number());
        return view(head(number), a);
    }

    /**
     * Approved → received: every unit is inspected. Sellable units go back on hand where the parcel arrived
     * (movement RETURNED); units not fit to sell are accepted but add no stock; refused units go back to the
     * customer. An exchange is then completed: the replacement is released for accepted pairs and cancelled
     * for refused ones.
     */
    @Transactional
    public AdminView receive(String number, ReceiveInput in) {
        Actor a = actor();
        Head h = lockHead(number, a, false);
        if (!a.manage() && !"STORE".equals(h.method())) {
            throw new ApiException(ErrorCode.ACCESS_DENIED, "You do not have permission to do this.");
        }
        if (!"APPROVED".equals(h.status())) {
            throw state(Set.of("RECEIVED", "COMPLETED").contains(h.status()) ? "This return was already received."
                    : "Approve the return before receiving it.");
        }
        long locationId;
        if (a.manage()) {
            if (in.locationId() == null) {
                throw invalid("locationId", "Choose where the items arrived.");
            }
            locationId = in.locationId();
        } else {
            if (a.store() == null) {
                throw new ApiException(ErrorCode.ACCESS_DENIED, "You need an assigned store to receive returns.");
            }
            locationId = a.store();
        }
        boolean activeLocation = jdbc.sql("SELECT count(*) FROM location WHERE id = :l AND active").param("l", locationId)
                .query(Integer.class).single() > 0;
        if (!activeLocation) {
            throw invalid("locationId", "Choose an active location.");
        }
        record Unit(long id, long orderItemId, Long variantId, int quantity) {
        }
        Map<Long, Unit> units = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT ri.id, ri.order_item_id, oi.variant_id, ri.quantity
                        FROM return_item ri JOIN order_item oi ON oi.id = ri.order_item_id WHERE ri.return_id = :r ORDER BY ri.id
                        """)
                .param("r", h.id())
                .query((rs, n) -> units.put(rs.getLong("id"), new Unit(rs.getLong("id"), rs.getLong("order_item_id"),
                        (Long) rs.getObject("variant_id"), rs.getInt("quantity"))))
                .list();
        Map<Long, Inspection> checked = new HashMap<>();
        List<FieldErrorDto> errors = new ArrayList<>();
        for (int i = 0; i < in.items().size(); i++) {
            Inspection x = in.items().get(i);
            Unit u = units.get(x.returnItemId());
            String note = blank(x.note());
            if (u == null || checked.containsKey(x.returnItemId())) {
                errors.add(new FieldErrorDto("items[" + i + "].returnItemId", "Invalid", "This item isn't in the return."));
            } else if ("REFUSED".equals(x.condition()) && note == null) {
                errors.add(new FieldErrorDto("items[" + i + "].note", "Required", "Say why the item is refused; the customer reads it."));
            } else if ("SELLABLE".equals(x.condition()) && u.variantId() == null) {
                errors.add(new FieldErrorDto("items[" + i + "].condition", "Invalid",
                        "This size is no longer in the catalogue, so it can't go back in stock. Choose not sellable."));
            } else {
                checked.put(x.returnItemId(), x);
            }
        }
        if (errors.isEmpty() && checked.size() != units.size()) {
            errors.add(new FieldErrorDto("items", "Required", "Inspect every item in the return."));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Check the inspection.", errors);
        }
        int restocked = 0;
        List<Integer> refusedExchange = new ArrayList<>(); // units refused per item, in the items' order
        for (Unit u : units.values()) {
            Inspection x = checked.get(u.id());
            if ("SELLABLE".equals(x.condition())) {
                ledger.change(u.variantId(), locationId, u.quantity(),
                        new StockLedger.Movement("RETURNED", h.number(), a.id(), null, null));
                restocked += u.quantity();
            }
            refusedExchange.add("REFUSED".equals(x.condition()) ? u.quantity() : 0);
            jdbc.sql("UPDATE return_item SET condition = :c, inspection_note = :n WHERE id = :id")
                    .param("c", x.condition()).param("n", blank(x.note())).param("id", u.id()).update();
        }
        jdbc.sql("UPDATE return_request SET received_location_id = :l, received_at = :now WHERE id = :id")
                .param("l", locationId).param("now", Timestamp.from(clock.instant())).param("id", h.id()).update();
        long refused = checked.values().stream().filter(x -> "REFUSED".equals(x.condition())).count();
        String note = refused == 0 ? null : refused + " item(s) refused at inspection";
        move(h, "APPROVED", "RECEIVED", "Approve the return before receiving it.", note, a.id());
        String where = jdbc.sql("SELECT name FROM location WHERE id = :l").param("l", locationId).query(String.class).single();
        audit.record(a.id(), new Change("return.receive", "return", h.number(), "Received " + h.number() + " at " + where
                + ": " + restocked + " unit(s) back in stock", Map.of("status", "APPROVED"),
                Map.of("status", "RECEIVED", "locationId", locationId, "restocked", restocked)));
        if ("EXCHANGE".equals(h.type()) && h.replacementOrderId() != null) {
            completeExchange(h, refusedExchange, units.size() == refused, a);
        }
        log.info("Return {} received ({} unit(s) restocked)", h.number(), restocked);
        return view(head(number), a);
    }

    private void completeExchange(Head h, List<Integer> refused, boolean allRefused, Actor a) {
        long replacement = h.replacementOrderId();
        String replacementNumber = orders.number(replacement);
        if (allRefused) {
            orders.cancelExchange(replacement, "Returned pair refused at inspection (" + h.number() + ")", a.id());
        } else {
            // Approving copied the items to the replacement one by one, in this order.
            List<Long> lines = orders.lineIds(replacement);
            Map<Long, Integer> cancel = new LinkedHashMap<>();
            for (int i = 0; i < refused.size(); i++) {
                if (refused.get(i) > 0) {
                    cancel.put(lines.get(i), refused.get(i));
                }
            }
            orders.cancelExchangeUnits(replacement, cancel, "Returned pair refused at inspection (" + h.number() + ")", a.id());
            orders.releaseExchange(replacement, h.number(), a.id());
        }
        jdbc.sql("UPDATE return_request SET status = 'COMPLETED', completed_at = :now, version = version + 1, updated_at = now() WHERE id = :id")
                .param("now", Timestamp.from(clock.instant())).param("id", h.id()).update();
        returns.history(h.id(), "RECEIVED", "COMPLETED", allRefused ? "Exchange closed: nothing to send"
                : "Replacement " + replacementNumber + " released", a.id());
        Lang l = h.lang();
        List<String> paragraphs = new ArrayList<>();
        paragraphs.add(l.t("We've received your exchange " + h.number() + ".", "Nous avons reçu votre échange " + h.number() + "."));
        List<String> refusedNotes = jdbc.sql("""
                        SELECT oi.product_name || :size || oi.size_label || ': ' || ri.inspection_note FROM return_item ri
                        JOIN order_item oi ON oi.id = ri.order_item_id WHERE ri.return_id = :r AND ri.condition = 'REFUSED'
                        """)
                .param("r", h.id()).param("size", l.t(", size ", ", pointure ")).query(String.class).list();
        if (!refusedNotes.isEmpty()) {
            paragraphs.add(allRefused
                    ? l.t("We couldn't accept the pair and will send it back to you:",
                            "Nous n’avons pas pu accepter la paire et vous la renverrons :")
                    : l.t("We couldn't accept some pairs and will send them back to you:",
                            "Nous n’avons pas pu accepter certaines paires et vous les renverrons :"));
            paragraphs.addAll(refusedNotes);
        }
        paragraphs.add(allRefused
                ? l.t("So we've released the size we were holding. Nothing has been charged.",
                        "Nous avons donc libéré la pointure réservée. Rien n’a été facturé.")
                : l.t("Your new size is on its way in order " + replacementNumber + ". We'll email you when it ships.",
                        "Votre nouvelle pointure part dans la commande " + replacementNumber + ". Nous vous écrirons à l’expédition."));
        outbox.enqueueEmail(h.email(), new EmailContent(
                l.t("Your exchange " + h.number() + " is complete", "Votre échange " + h.number() + " est terminé"),
                EmailContent.hi(l, h.firstName()), paragraphs, viewReturn(l), returns.link(l, h.userId(), h.number()),
                questions(l), l));
    }

    /**
     * Received → completed: refunds what staff confirm for each item (never more than was paid for it; less only
     * with a note; nothing for refused items), plus the delivery charge when the reason is our fault and it
     * was not refunded before. Never more than is left on the order. Card first, then gift card (D71).
     */
    @Transactional
    public AdminView refund(String number, RefundInput in) {
        Actor a = actor();
        if (!a.refund()) {
            throw new ApiException(ErrorCode.ACCESS_DENIED, "You do not have permission to do this.");
        }
        Head h = lockHead(number, a, true);
        if (!"RECEIVED".equals(h.status())) {
            throw state("COMPLETED".equals(h.status()) ? "This return is already complete." : "Receive the items before refunding.");
        }
        if ("EXCHANGE".equals(h.type())) {
            throw state("Exchanges are completed when the items are received.");
        }
        orders.lockForRefund(h.orderId()); // before working out what is left, so the delivery charge goes back once
        Money m = money(h);
        List<FieldErrorDto> errors = new ArrayList<>();
        Map<Long, BigDecimal> amounts = new HashMap<>();
        Map<Long, String> notes = new HashMap<>();
        for (int i = 0; i < in.items().size(); i++) {
            ItemRefund r = in.items().get(i);
            Priced p = m.items().get(r.returnItemId());
            BigDecimal amount = r.amount().setScale(2, RoundingMode.UNNECESSARY);
            String note = blank(r.note());
            if (p == null || amounts.containsKey(r.returnItemId())) {
                errors.add(new FieldErrorDto("items[" + i + "].returnItemId", "Invalid", "This item isn't in the return."));
            } else if ("REFUSED".equals(p.condition()) && amount.signum() > 0) {
                errors.add(new FieldErrorDto("items[" + i + "].amount", "Invalid", "Refused items are not refunded."));
            } else if (amount.compareTo(p.max()) > 0) {
                errors.add(new FieldErrorDto("items[" + i + "].amount", "TooMuch",
                        "At most " + money(p.max()) + " is left to refund for this item."));
            } else if (amount.compareTo(p.max()) < 0 && !"REFUSED".equals(p.condition()) && note == null) {
                errors.add(new FieldErrorDto("items[" + i + "].note", "Required",
                        "Say why less than was paid goes back; the customer reads it."));
            } else {
                amounts.put(r.returnItemId(), amount);
                notes.put(r.returnItemId(), note);
            }
        }
        if (errors.isEmpty() && amounts.size() != m.items().size()) {
            errors.add(new FieldErrorDto("items", "Required", "Give an amount for every item in the return (0 for none)."));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Check the refund.", errors);
        }
        BigDecimal total = amounts.values().stream().reduce(ZERO, BigDecimal::add).add(m.delivery());
        if (total.compareTo(m.refundable()) > 0) {
            throw invalid("items", "At most " + money(m.refundable()) + " is left to refund on this order.");
        }
        RefundDone done = null;
        if (total.signum() > 0) {
            Map<Long, RefundMath.Part> lines = new LinkedHashMap<>();
            m.items().forEach((id, p) -> {
                if (amounts.get(id).signum() > 0) {
                    lines.merge(p.orderItemId(), new RefundMath.Part(p.quantity(), amounts.get(id)),
                            (x, y) -> new RefundMath.Part(x.quantity() + y.quantity(), x.amount().add(y.amount())));
                }
            });
            done = orders.refundReturn(h.orderId(), total, lines, "Return " + h.number(), a.id());
        }
        for (var e : amounts.entrySet()) {
            jdbc.sql("UPDATE return_item SET refund_amount = :a, refund_note = :n WHERE id = :id")
                    .param("a", e.getValue()).param("n", notes.get(e.getKey())).param("id", e.getKey()).update();
        }
        jdbc.sql("""
                        UPDATE return_request SET refund_id = :r, refund_amount = :a, delivery_refunded = :d, completed_at = :now
                        WHERE id = :id
                        """)
                .param("r", done == null ? null : done.refundId(), java.sql.Types.BIGINT).param("a", total)
                .param("d", m.delivery().signum() > 0).param("now", Timestamp.from(clock.instant())).param("id", h.id()).update();
        move(h, "RECEIVED", "COMPLETED", "Receive the items before refunding.",
                total.signum() > 0 ? "Refunded " + money(total) : "Completed without a refund", a.id());
        audit.record(a.id(), new Change("return.refund", "return", h.number(), "Refunded " + money(total) + " for " + h.number(),
                Map.of("status", "RECEIVED"), Map.of("status", "COMPLETED", "amount", total, "delivery", m.delivery())));
        Lang l = h.lang();
        List<String> paragraphs = new ArrayList<>();
        if (done != null) {
            String where = orders.refundDestination(l, h.orderId(), done.cardPart(), done.giftPart());
            paragraphs.add(l.t("We've refunded " + l.money(total) + " for return " + h.number() + " (order " + h.orderNumber() + ")"
                            + where + ".",
                    "Nous avons remboursé " + l.money(total) + " pour le retour " + h.number() + " (commande " + h.orderNumber() + ")"
                            + where + "."));
            if (m.delivery().signum() > 0) {
                paragraphs.add(l.t("This includes the delivery charge of " + l.money(m.delivery()) + ", since the item wasn't right.",
                        "Cela comprend les frais de livraison de " + l.money(m.delivery()) + ", puisque l’article n’était pas conforme."));
            }
        } else {
            paragraphs.add(l.t("Return " + h.number() + " is complete. There was nothing to refund.",
                    "Le retour " + h.number() + " est terminé. Il n’y avait rien à rembourser."));
        }
        jdbc.sql("""
                        SELECT oi.product_name || :size || oi.size_label || ': ' || COALESCE(ri.refund_note, ri.inspection_note)
                        FROM return_item ri JOIN order_item oi ON oi.id = ri.order_item_id
                        WHERE ri.return_id = :r AND (ri.refund_note IS NOT NULL OR ri.condition = 'REFUSED')
                        ORDER BY ri.id
                        """)
                .param("r", h.id()).param("size", l.t(", size ", ", pointure ")).query(String.class).list().forEach(paragraphs::add);
        if (done != null) {
            paragraphs.add(done.cardPart().signum() > 0
                    ? l.t("Card refunds can take 5 to 10 business days to appear on your statement.",
                            "Les remboursements sur carte peuvent prendre de 5 à 10 jours ouvrables à paraître sur votre relevé.")
                    : l.t("The amount is back on your gift card now.", "Le montant est déjà de retour sur votre carte-cadeau."));
        }
        outbox.enqueueEmail(h.email(), new EmailContent(done != null
                ? l.t("We've refunded " + l.money(total) + " for return " + h.number(),
                        "Nous avons remboursé " + l.money(total) + " pour le retour " + h.number())
                : l.t("Your return " + h.number() + " is complete", "Votre retour " + h.number() + " est terminé"),
                EmailContent.hi(l, h.firstName()), paragraphs, viewReturn(l), returns.link(l, h.userId(), h.number()),
                questions(l), l));
        log.info("Return {} completed, refund {}", h.number(), total);
        return view(head(number), a);
    }

    private static String viewReturn(Lang l) {
        return l.t("View your return", "Voir votre retour");
    }

    private static String questions(Lang l) {
        return l.t("Questions? Just reply to this email.", "Des questions? Répondez simplement à ce courriel.");
    }

    // --- money ------------------------------------------------------------------------------------

    record Priced(long orderItemId, int quantity, String condition, BigDecimal max) {
    }

    /** What is left to refund for each returned item, the delivery share that goes back, and what is left on the order. */
    record Money(Map<Long, Priced> items, BigDecimal delivery, BigDecimal refundable) {
    }

    Money money(Head h) {
        record Row(long id, long orderItemId, int quantity, String condition) {
        }
        List<Row> rows = jdbc.sql("SELECT id, order_item_id, quantity, condition FROM return_item WHERE return_id = :r ORDER BY id")
                .param("r", h.id())
                .query((rs, n) -> new Row(rs.getLong("id"), rs.getLong("order_item_id"), rs.getInt("quantity"), rs.getString("condition")))
                .list();
        RefundMath.Order charged = orders.charged(h.orderId());
        // Refunds before this return's own, and the units cancelled or sent back before it (D143).
        Long own = jdbc.sql("SELECT refund_id FROM return_request WHERE id = :r AND refund_id IS NOT NULL").param("r", h.id())
                .query(Long.class).optional().orElse(null);
        List<RefundMath.Past> past = orders.pastRefunds(h.orderId(), own);
        Map<Long, Integer> gone = new HashMap<>();
        jdbc.sql("""
                        SELECT oi.id, oi.cancelled_quantity + COALESCE((
                            SELECT sum(i.quantity) FROM return_item i JOIN return_request x ON x.id = i.return_id
                            JOIN return_request me ON me.id = :r
                            WHERE i.order_item_id = oi.id AND x.id <> me.id AND x.status = 'COMPLETED'
                              AND i.condition IS DISTINCT FROM 'REFUSED'
                              AND (me.completed_at IS NULL OR x.completed_at < me.completed_at)), 0)::INT AS gone
                        FROM order_item oi WHERE oi.order_id = :o
                        """)
                .param("r", h.id()).param("o", h.orderId())
                .query((rs, n) -> gone.put(rs.getLong("id"), rs.getInt("gone"))).list();
        Map<Long, Priced> items = new LinkedHashMap<>();
        for (Row r : rows) {
            BigDecimal max = RefundMath.left(charged, r.orderItemId(), r.quantity(), gone.get(r.orderItemId()), past);
            items.put(r.id(), new Priced(r.orderItemId(), r.quantity(), r.condition(), max));
            if (!"REFUSED".equals(r.condition())) {
                gone.merge(r.orderItemId(), r.quantity(), Integer::sum);
            }
        }
        boolean deliveryDone = jdbc.sql("SELECT count(*) FROM return_request WHERE order_id = :o AND delivery_refunded AND id <> :id")
                .param("o", h.orderId()).param("id", h.id()).query(Integer.class).single() > 0;
        boolean accepted = rows.stream().anyMatch(r -> r.condition() == null || !"REFUSED".equals(r.condition()));
        BigDecimal delivery = ReturnStatuses.OUR_FAULT.contains(h.reason()) && "RETURN".equals(h.type()) && !deliveryDone && accepted
                ? RefundMath.delivery(charged) : ZERO;
        return new Money(items, delivery, orders.refundable(h.orderId()));
    }

    // --- view -------------------------------------------------------------------------------------

    private AdminView view(Head h, Actor a) {
        Money m = money(h);
        BigDecimal left = m.refundable().subtract(m.delivery()).max(ZERO);
        Map<Long, BigDecimal> suggested = new HashMap<>();
        for (var e : m.items().entrySet()) {
            BigDecimal s = "REFUSED".equals(e.getValue().condition()) ? ZERO : e.getValue().max().min(left);
            suggested.put(e.getKey(), s);
            left = left.subtract(s);
        }
        List<AdminItem> items = jdbc.sql("""
                        SELECT ri.id, ri.order_item_id, oi.sku, oi.product_name, oi.brand_name, oi.colourway, oi.size_label,
                               ri.quantity, v.sku AS exchange_sku, ri.exchange_size_label, ri.condition, ri.inspection_note,
                               ri.refund_amount, ri.refund_note
                        FROM return_item ri JOIN order_item oi ON oi.id = ri.order_item_id
                        LEFT JOIN product_variant v ON v.id = ri.exchange_variant_id
                        WHERE ri.return_id = :r ORDER BY ri.id
                        """)
                .param("r", h.id())
                .query((rs, n) -> {
                    long id = rs.getLong("id");
                    return new AdminItem(id, rs.getLong("order_item_id"), rs.getString("sku"), rs.getString("product_name"),
                            rs.getString("brand_name"), rs.getString("colourway"), rs.getString("size_label"), rs.getInt("quantity"),
                            rs.getString("exchange_sku"), rs.getString("exchange_size_label"), rs.getString("condition"),
                            rs.getString("inspection_note"), m.items().get(id).max(), suggested.get(id),
                            rs.getBigDecimal("refund_amount"), rs.getString("refund_note"));
                })
                .list();
        List<AdminEvent> history = jdbc.sql("""
                        SELECT h.from_status, h.to_status, h.note, h.created_at, u.first_name || ' ' || u.last_name AS by
                        FROM return_status_history h LEFT JOIN app_user u ON u.id = h.user_id WHERE h.return_id = :r
                        ORDER BY h.created_at, h.id
                        """)
                .param("r", h.id())
                .query((rs, n) -> new AdminEvent(rs.getString("from_status"), rs.getString("to_status"), rs.getString("note"),
                        rs.getString("by"), rs.getTimestamp("created_at").toInstant()))
                .list();
        List<Location> locations = a.manage() ? jdbc.sql("SELECT id, name, type FROM location WHERE active ORDER BY type DESC, name")
                .query((rs, n) -> new Location(rs.getLong("id"), rs.getString("name"), rs.getString("type"))).list() : List.of();
        Location assigned = a.store() == null ? null : jdbc.sql("SELECT id, name, type FROM location WHERE id = :l")
                .param("l", a.store()).query((rs, n) -> new Location(rs.getLong("id"), rs.getString("name"), rs.getString("type")))
                .optional().orElse(null);
        boolean exchange = "EXCHANGE".equals(h.type());
        String status = h.status();
        Actions actions = new Actions(
                a.manage() && "REQUESTED".equals(status),
                a.manage() && ReturnStatuses.mayMove(status, "REJECTED"),
                "APPROVED".equals(status) && (a.manage() || (a.receive() && a.store() != null && "STORE".equals(h.method()))),
                a.refund() && "RECEIVED".equals(status) && !exchange);
        return jdbc.sql("""
                        SELECT r.*, o.first_name, o.last_name, o.email, o.user_id AS order_user, x.order_number AS replacement,
                               x.status AS replacement_status, l.id AS loc_id, l.name AS loc_name, l.type AS loc_type
                        FROM return_request r JOIN customer_order o ON o.id = r.order_id
                        LEFT JOIN customer_order x ON x.id = r.replacement_order_id
                        LEFT JOIN location l ON l.id = r.received_location_id WHERE r.id = :r
                        """)
                .param("r", h.id())
                .query((rs, n) -> new AdminView(rs.getString("return_number"), h.orderNumber(), rs.getString("type"),
                        rs.getString("method"), rs.getString("reason"), rs.getString("comment"), status,
                        rs.getString("decision_note"), rs.getString("first_name") + " " + rs.getString("last_name"),
                        rs.getString("email"), rs.getObject("order_user") == null, items, m.delivery(), m.refundable(),
                        rs.getBigDecimal("refund_amount"), rs.getBoolean("delivery_refunded"), rs.getString("replacement"),
                        rs.getString("replacement_status"),
                        rs.getObject("loc_id") == null ? null : new Location(rs.getLong("loc_id"), rs.getString("loc_name"),
                                rs.getString("loc_type")),
                        assigned, locations, rs.getTimestamp("created_at").toInstant(), history, actions))
                .single();
    }

    // --- helpers ----------------------------------------------------------------------------------

    /** Finds and locks the return for a change; {@code manageOnly}: store staff may not do this step. */
    private Head lockHead(String number, Actor a, boolean manageOnly) {
        Head h = head(number);
        if (!a.sees(h)) {
            throw ApiException.notFound("Return");
        }
        if (manageOnly && !a.manage()) {
            throw new ApiException(ErrorCode.ACCESS_DENIED, "You do not have permission to do this.");
        }
        jdbc.sql("SELECT id FROM return_request WHERE id = :id FOR UPDATE").param("id", h.id()).query(Long.class).single();
        return head(number);
    }

    private void move(Head h, String from, String to, String refusal, String note, long userId) {
        if (!from.equals(h.status()) || !ReturnStatuses.mayMove(from, to)) {
            throw state(refusal);
        }
        jdbc.sql("UPDATE return_request SET status = :s, version = version + 1, updated_at = now() WHERE id = :id")
                .param("s", to).param("id", h.id()).update();
        returns.history(h.id(), from, to, note, userId);
    }

    private static String money(BigDecimal amount) {
        return "$" + amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static ApiException state(String message) {
        return new ApiException(ErrorCode.ORDER_STATE, message);
    }

    private static ApiException invalid(String field, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "Check the highlighted fields.",
                List.of(new FieldErrorDto(field, "Invalid", message)));
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
