package com.blockandsole.returns;

import com.blockandsole.inventory.StockService;
import com.blockandsole.notification.EmailContent;
import com.blockandsole.notification.MailSettings;
import com.blockandsole.notification.OutboxService;
import com.blockandsole.order.OrderService;
import com.blockandsole.order.RefundMath;
import com.blockandsole.returns.ReturnApi.NewItem;
import com.blockandsole.returns.ReturnApi.NewReturn;
import com.blockandsole.returns.ReturnApi.OptionItem;
import com.blockandsole.returns.ReturnApi.Options;
import com.blockandsole.returns.ReturnApi.ReturnEvent;
import com.blockandsole.returns.ReturnApi.ReturnItemView;
import com.blockandsole.returns.ReturnApi.ReturnPage;
import com.blockandsole.returns.ReturnApi.ReturnSummary;
import com.blockandsole.returns.ReturnApi.ReturnView;
import com.blockandsole.returns.ReturnApi.SizeOption;
import com.blockandsole.settings.SettingService;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.FrenchMessages;
import com.blockandsole.shared.i18n.Lang;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Returns and exchanges for customers and guests (spec section 15). A customer (or a guest with the order
 * number and email) picks units of a delivered or collected order, a reason, and how the items come back;
 * the request is checked against the return window and what is still returnable, then staff take over
 * ({@link ReturnAdminService}). Order data is read here; every change to an order, stock or money goes
 * through {@link OrderService} and the inventory services.
 */
@Service
public class ReturnService {

    private static final Logger log = LoggerFactory.getLogger(ReturnService.class);
    private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();
    static final Map<String, String> REASONS = Map.of("TOO_SMALL", "too small", "TOO_BIG", "too big",
            "CHANGED_MIND", "changed my mind", "NOT_AS_DESCRIBED", "not as described", "DAMAGED", "damaged or faulty",
            "WRONG_ITEM", "wrong item sent", "OTHER", "other");

    private final JdbcClient jdbc;
    private final OrderService orders;
    private final StockService stock;
    private final SettingService settings;
    private final OutboxService outbox;
    private final MailSettings mail;
    private final Clock clock;

    ReturnService(JdbcClient jdbc, OrderService orders, StockService stock, SettingService settings, OutboxService outbox,
                  MailSettings mail, Clock clock) {
        this.jdbc = jdbc;
        this.orders = orders;
        this.stock = stock;
        this.settings = settings;
        this.outbox = outbox;
        this.mail = mail;
        this.clock = clock;
    }

    // --- finding the order -----------------------------------------------------------------------

    /** The order of this account, or 404. */
    @Transactional(readOnly = true)
    public long ownOrder(String orderNumber, long userId) {
        return orders.userOrderId(orderNumber.trim().toUpperCase(Locale.ROOT), userId)
                .orElseThrow(() -> ApiException.notFound("Order"));
    }

    // --- options ----------------------------------------------------------------------------------

    record OrderFacts(long id, String number, String status, String payment, Long userId, String email,
                      String firstName, boolean exchange, Instant deliveredAt) {
    }

    OrderFacts facts(long orderId) {
        return jdbc.sql("""
                        SELECT o.id, o.order_number, o.status, o.payment_status, o.user_id, o.email, o.first_name,
                               o.exchange_return_id IS NOT NULL AS exchange,
                               (SELECT min(h.created_at) FROM order_status_history h WHERE h.order_id = o.id AND h.field = 'ORDER'
                                AND h.to_status IN ('DELIVERED', 'COLLECTED')) AS delivered_at
                        FROM customer_order o WHERE o.id = :id
                        """)
                .param("id", orderId)
                .query((rs, n) -> {
                    Timestamp delivered = rs.getTimestamp("delivered_at");
                    return new OrderFacts(rs.getLong("id"), rs.getString("order_number"), rs.getString("status"),
                            rs.getString("payment_status"), (Long) rs.getObject("user_id"), rs.getString("email"),
                            rs.getString("first_name"), rs.getBoolean("exchange"),
                            delivered == null ? null : delivered.toInstant());
                })
                .single();
    }

    int windowDays() {
        return settings.text("returns.window-days").map(v -> {
            try {
                return Integer.parseInt(v);
            } catch (NumberFormatException e) {
                return 30;
            }
        }).orElse(30);
    }

    /** Why the order cannot be returned now, or empty when it can. */
    Optional<String> ineligible(OrderFacts o, int days) {
        if (o.exchange()) {
            return Optional.of("Pairs sent as an exchange can't be returned online. Reply to your exchange email and we'll help.");
        }
        if (!"DELIVERED".equals(o.status()) && !"COLLECTED".equals(o.status()) || o.deliveredAt() == null) {
            return Optional.of("You can return items once the order has been delivered or picked up.");
        }
        if (!"PAID".equals(o.payment()) && !"PARTIALLY_REFUNDED".equals(o.payment())) {
            return Optional.of("This order has been refunded in full.");
        }
        if (clock.instant().isAfter(o.deliveredAt().plus(Duration.ofDays(days)))) {
            return Optional.of("The " + days + "-day return window for this order has ended.");
        }
        return Optional.empty();
    }

    record Line(long id, Long variantId, Long colourwayId, String sku, String name, String brand, String colourway,
                String size, int quantity, int cancelled, String taxCategory, int taken) {
        int returnable() {
            return "GIFT_CARD".equals(taxCategory) ? 0 : Math.max(0, quantity - cancelled - taken);
        }
    }

    List<Line> lines(long orderId) {
        return jdbc.sql("""
                        SELECT oi.id, oi.variant_id, v.colourway_id, oi.sku, oi.product_name, oi.brand_name, oi.colourway,
                               oi.size_label, oi.quantity, oi.cancelled_quantity, oi.tax_category,
                               COALESCE((SELECT sum(ri.quantity) FROM return_item ri JOIN return_request r ON r.id = ri.return_id
                                         WHERE ri.order_item_id = oi.id AND r.status <> 'REJECTED'), 0) AS taken
                        FROM order_item oi LEFT JOIN product_variant v ON v.id = oi.variant_id
                        WHERE oi.order_id = :o ORDER BY oi.id
                        """)
                .param("o", orderId)
                .query((rs, n) -> new Line(rs.getLong("id"), (Long) rs.getObject("variant_id"), (Long) rs.getObject("colourway_id"),
                        rs.getString("sku"), rs.getString("product_name"), rs.getString("brand_name"), rs.getString("colourway"),
                        rs.getString("size_label"), rs.getInt("quantity"), rs.getInt("cancelled_quantity"),
                        rs.getString("tax_category"), rs.getInt("taken")))
                .list();
    }

    record Size(long variantId, String sku, String label) {
    }

    /** Other sizes of the same colourway that are on sale. */
    private List<Size> otherSizes(Line line) {
        if (line.colourwayId() == null) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT v.id, v.sku, v.size_label FROM product_variant v
                        JOIN colourway c ON c.id = v.colourway_id JOIN product p ON p.id = c.product_id
                        WHERE v.colourway_id = :c AND v.id <> :v AND v.active AND p.status = 'ACTIVE'
                        ORDER BY v.size_sort, v.id
                        """)
                .param("c", line.colourwayId()).param("v", line.variantId())
                .query((rs, n) -> new Size(rs.getLong("id"), rs.getString("sku"), rs.getString("size_label")))
                .list();
    }

    @Transactional(readOnly = true)
    public Options options(long orderId) {
        OrderFacts o = facts(orderId);
        int days = windowDays();
        Optional<String> why = ineligible(o, days);
        List<Line> lines = lines(orderId);
        Map<Long, Integer> one = new HashMap<>();
        lines.forEach(l -> one.put(l.id(), 1));
        Map<Long, BigDecimal> perUnit = RefundMath.items(orders.charged(orderId), one);
        List<OptionItem> items = new ArrayList<>();
        for (Line l : lines) {
            List<SizeOption> sizes = why.isPresent() || l.returnable() == 0 ? List.of()
                    : otherSizes(l).stream().map(s -> new SizeOption(s.sku(), s.label(), stock.availableOnline(s.variantId()) > 0))
                    .toList();
            items.add(new OptionItem(l.id(), l.name(), l.brand(), l.colourway(), l.size(), l.quantity() - l.cancelled(),
                    why.isPresent() ? 0 : l.returnable(), perUnit.get(l.id()), sizes));
        }
        if (why.isEmpty() && items.stream().allMatch(i -> i.returnable() == 0)) {
            why = Optional.of("Every item on this order is already in a return.");
        }
        return new Options(o.number(), why.isEmpty(), FrenchMessages.in(Lang.ofRequest(), why.orElse(null)), o.deliveredAt(),
                o.deliveredAt() == null ? null : o.deliveredAt().plus(Duration.ofDays(days)), days, items,
                summaries("r.order_id = :id", Map.<String, Object>of("id", orderId), 50, 0));
    }

    // --- creating ---------------------------------------------------------------------------------

    /**
     * Records a return request for the order (signed-in owner, or a guest who proved number and email).
     * Locks the order so two requests at once cannot both take the same units. The customer gets an email.
     */
    @Transactional
    public ReturnView create(long orderId, NewReturn in) {
        jdbc.sql("SELECT id FROM customer_order WHERE id = :id FOR UPDATE").param("id", orderId).query(Long.class).single();
        OrderFacts o = facts(orderId);
        int days = windowDays();
        ineligible(o, days).ifPresent(why -> {
            throw new ApiException(ErrorCode.ORDER_STATE, why);
        });
        boolean exchange = "EXCHANGE".equals(in.type());
        Map<Long, Line> byId = new HashMap<>();
        lines(orderId).forEach(l -> byId.put(l.id(), l));
        Map<Long, Integer> asked = new LinkedHashMap<>();
        Map<Long, Size> wanted = new HashMap<>();
        List<FieldErrorDto> errors = new ArrayList<>();
        for (int i = 0; i < in.items().size(); i++) {
            NewItem item = in.items().get(i);
            Line line = byId.get(item.orderItemId());
            if (line == null) {
                errors.add(new FieldErrorDto("items[" + i + "].orderItemId", "Invalid", "This item isn't on the order."));
                continue;
            }
            if (asked.containsKey(line.id())) {
                errors.add(new FieldErrorDto("items[" + i + "].orderItemId", "Duplicate", "Choose each item once."));
                continue;
            }
            if (item.quantity() > line.returnable()) {
                errors.add(new FieldErrorDto("items[" + i + "].quantity", "TooMany", line.returnable() == 0
                        ? ("GIFT_CARD".equals(line.taxCategory()) ? "Gift cards are final sale." : "This item is already in a return.")
                        : "You can return at most " + line.returnable() + " of this item."));
                continue;
            }
            asked.put(line.id(), item.quantity());
            String sku = item.exchangeSku() == null || item.exchangeSku().isBlank() ? null : item.exchangeSku().trim();
            if (!exchange) {
                if (sku != null) {
                    errors.add(new FieldErrorDto("items[" + i + "].exchangeSku", "Invalid", "Choose an exchange to pick a new size."));
                }
                continue;
            }
            if (sku == null) {
                errors.add(new FieldErrorDto("items[" + i + "].exchangeSku", "Required", "Choose the size you want instead."));
                continue;
            }
            Optional<Size> size = otherSizes(line).stream().filter(s -> s.sku().equalsIgnoreCase(sku)).findFirst();
            if (size.isEmpty()) {
                errors.add(new FieldErrorDto("items[" + i + "].exchangeSku", "Invalid",
                        "Choose another size of the same shoe and colour."));
            } else if (stock.availableOnline(size.get().variantId()) < item.quantity()) {
                errors.add(new FieldErrorDto("items[" + i + "].exchangeSku", "OutOfStock",
                        "Size " + size.get().label() + " is sold out. Choose another size or a refund."));
            } else {
                wanted.put(line.id(), size.get());
            }
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Check the items in your return.", errors);
        }
        String comment = in.comment() == null || in.comment().isBlank() ? null : in.comment().trim();
        String number = newNumber();
        long id = jdbc.sql("""
                        INSERT INTO return_request (return_number, order_id, user_id, type, method, reason, comment, created_at, updated_at)
                        VALUES (:n, :o, :u, :t, :m, :r, :c, :now, :now) RETURNING id
                        """)
                .param("n", number).param("o", orderId).param("u", o.userId(), java.sql.Types.BIGINT).param("t", in.type())
                .param("m", in.method()).param("r", in.reason()).param("c", comment)
                .param("now", Timestamp.from(clock.instant()))
                .query(Long.class).single();
        asked.forEach((itemId, qty) -> {
            Size s = wanted.get(itemId);
            jdbc.sql("""
                            INSERT INTO return_item (return_id, order_item_id, quantity, exchange_variant_id, exchange_size_label)
                            VALUES (:r, :i, :q, :v, :s)
                            """)
                    .param("r", id).param("i", itemId).param("q", qty)
                    .param("v", s == null ? null : s.variantId(), java.sql.Types.BIGINT).param("s", s == null ? null : s.label())
                    .update();
        });
        history(id, null, "REQUESTED", null, null);
        // The customer is asking from a page in their language right now (D110).
        Lang lang = Lang.ofRequest();
        List<String> paragraphs = new ArrayList<>();
        paragraphs.add(lang.t("We've received your " + (exchange ? "exchange" : "return") + " request " + number
                        + " for order " + o.number() + ".",
                "Nous avons reçu votre demande " + (exchange ? "d’échange " : "de retour ") + number
                        + " pour la commande " + o.number() + "."));
        String size = lang.t(", size ", ", pointure ");
        asked.forEach((itemId, qty) -> {
            Line l = byId.get(itemId);
            Size s = wanted.get(itemId);
            paragraphs.add(qty + " × " + l.brand() + " " + l.name() + size + l.size()
                    + (s == null ? "" : lang.t(" → size ", " → pointure ") + s.label()));
        });
        paragraphs.add(lang.t("We'll check it and email you within two business days. Please don't send anything until we approve it.",
                "Nous l’examinerons et vous écrirons d’ici deux jours ouvrables. N’envoyez rien avant notre approbation."));
        outbox.enqueueEmail(o.email(), new EmailContent(
                lang.t("We've received your return request " + number, "Nous avons reçu votre demande de retour " + number),
                EmailContent.hi(lang, o.firstName()), paragraphs, lang.t("View your return", "Voir votre retour"),
                link(lang, o.userId(), number),
                lang.t("Questions? Just reply to this email.", "Des questions? Répondez simplement à ce courriel."), lang));
        log.info("Return {} requested for order {} ({} line(s))", number, o.number(), asked.size());
        return view(id);
    }

    // --- reading ----------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public ReturnPage list(long userId, int page, int pageSize) {
        List<ReturnSummary> items = summaries("r.user_id = :u", Map.<String, Object>of("u", userId), pageSize, (page - 1L) * pageSize);
        long total = jdbc.sql("SELECT count(*) FROM return_request WHERE user_id = :u").param("u", userId).query(Long.class).single();
        return new ReturnPage(items, page, pageSize, total);
    }

    /** This account's return, or 404 (another customer's return is a 404, never 403). */
    @Transactional(readOnly = true)
    public ReturnView own(String returnNumber, long userId) {
        return jdbc.sql("SELECT id FROM return_request WHERE return_number = :n AND user_id = :u")
                .param("n", returnNumber.trim().toUpperCase(Locale.ROOT)).param("u", userId).query(Long.class).optional()
                .map(this::view).orElseThrow(() -> ApiException.notFound("Return"));
    }

    private List<ReturnSummary> summaries(String where, Map<String, Object> params, int limit, long offset) {
        var q = jdbc.sql("""
                SELECT r.return_number, o.order_number, r.type, r.status, r.refund_amount, r.created_at,
                       (SELECT sum(quantity) FROM return_item WHERE return_id = r.id) AS units
                FROM return_request r JOIN customer_order o ON o.id = r.order_id
                WHERE %s ORDER BY r.created_at DESC, r.id DESC LIMIT :limit OFFSET :offset
                """.formatted(where));
        for (var e : params.entrySet()) {
            q = q.param(e.getKey(), e.getValue());
        }
        return q.param("limit", limit).param("offset", offset)
                .query((rs, n) -> new ReturnSummary(rs.getString("return_number"), rs.getString("order_number"), rs.getString("type"),
                        rs.getString("status"), rs.getInt("units"), rs.getBigDecimal("refund_amount"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
    }

    ReturnView view(long id) {
        List<ReturnItemView> items = jdbc.sql("""
                        SELECT ri.id, oi.product_name, oi.brand_name, oi.colourway, oi.size_label, ri.quantity,
                               ri.exchange_size_label, ri.condition, ri.inspection_note, ri.refund_amount, ri.refund_note
                        FROM return_item ri JOIN order_item oi ON oi.id = ri.order_item_id WHERE ri.return_id = :r ORDER BY ri.id
                        """)
                .param("r", id)
                .query((rs, n) -> new ReturnItemView(rs.getLong("id"), rs.getString("product_name"), rs.getString("brand_name"),
                        rs.getString("colourway"), rs.getString("size_label"), rs.getInt("quantity"),
                        rs.getString("exchange_size_label"), rs.getString("condition"), rs.getString("inspection_note"),
                        rs.getBigDecimal("refund_amount"), rs.getString("refund_note")))
                .list();
        List<ReturnEvent> history = jdbc.sql("""
                        SELECT to_status, note, created_at FROM return_status_history WHERE return_id = :r ORDER BY created_at, id
                        """)
                .param("r", id)
                .query((rs, n) -> new ReturnEvent(rs.getString("to_status"), rs.getString("note"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
        String address = settings.text("store.address").orElse(null);
        return jdbc.sql("""
                        SELECT r.*, o.order_number, x.order_number AS replacement FROM return_request r
                        JOIN customer_order o ON o.id = r.order_id
                        LEFT JOIN customer_order x ON x.id = r.replacement_order_id WHERE r.id = :r
                        """)
                .param("r", id)
                .query((rs, n) -> new ReturnView(rs.getString("return_number"), rs.getString("order_number"), rs.getString("type"),
                        rs.getString("method"), rs.getString("reason"), rs.getString("comment"), rs.getString("status"),
                        rs.getString("decision_note"), items, rs.getBigDecimal("refund_amount"), rs.getBoolean("delivery_refunded"),
                        rs.getString("replacement"), address, rs.getTimestamp("created_at").toInstant(), history))
                .single();
    }

    // --- shared with the staff service -------------------------------------------------------------

    void history(long returnId, String from, String to, String note, Long userId) {
        jdbc.sql("""
                        INSERT INTO return_status_history (return_id, from_status, to_status, note, user_id, created_at)
                        VALUES (:r, :f, :t, :n, :u, :now)
                        """)
                .param("r", returnId).param("f", from).param("t", to).param("n", note)
                .param("u", userId, java.sql.Types.BIGINT).param("now", Timestamp.from(clock.instant())).update();
    }

    /** The customer's link: the return page for accounts, Track order for guests. */
    String link(Lang lang, Long userId, String returnNumber) {
        return mail.link(lang, userId == null ? "/track-order" : "/account/returns/" + returnNumber);
    }

    private static String newNumber() {
        StringBuilder b = new StringBuilder("RT-");
        for (int i = 0; i < 8; i++) {
            b.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return b.toString();
    }
}
