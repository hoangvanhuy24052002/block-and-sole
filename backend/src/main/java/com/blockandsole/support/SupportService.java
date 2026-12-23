package com.blockandsole.support;

import com.blockandsole.order.OrderService;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import com.blockandsole.support.AttachmentStore.Checked;
import com.blockandsole.support.SupportApi.AttachmentView;
import com.blockandsole.support.SupportApi.ContactOptions;
import com.blockandsole.support.SupportApi.MessageView;
import com.blockandsole.support.SupportApi.NewTicket;
import com.blockandsole.support.SupportApi.TicketPage;
import com.blockandsole.support.SupportApi.TicketSummary;
import com.blockandsole.support.SupportApi.TicketView;
import com.blockandsole.support.Tickets.Facts;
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
 * Support tickets for customers and guests (spec section 18, D94–D98). Customers reach their own tickets by
 * number and account (another account's ticket is a 404); guests reach one ticket through its private link.
 * Internal notes and priority never leave the staff side.
 */
@Service
public class SupportService {

    private static final Logger log = LoggerFactory.getLogger(SupportService.class);

    private final JdbcClient jdbc;
    private final Tickets tickets;
    private final AttachmentStore files;
    private final OrderService orders;
    private final SupportProperties properties;

    SupportService(JdbcClient jdbc, Tickets tickets, AttachmentStore files, OrderService orders, SupportProperties properties) {
        this.jdbc = jdbc;
        this.tickets = tickets;
        this.files = files;
        this.orders = orders;
        this.properties = properties;
    }

    @Transactional(readOnly = true)
    public ContactOptions options() {
        return new ContactOptions(tickets.listedStores(), properties.maxFiles(), (int) properties.maxFileSize().toMegabytes());
    }

    /** Checks files before the transaction starts, so a bad file never leaves a half-made ticket. */
    List<Checked> check(List<byte[]> uploads) {
        return files.check(uploads);
    }

    // --- opening ---------------------------------------------------------------------------------

    /** A ticket for this account (account page or contact form while signed in). */
    @Transactional
    public TicketView openForAccount(long userId, NewTicket in, List<Checked> attachments) {
        String order = orderNumber(in.orderNumber());
        Long location = location(in.storeId());
        if (order != null) {
            long orderId = orders.userOrderId(order, userId).orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED,
                    "Check the order number.", List.of(new FieldErrorDto("orderNumber", "NOT_FOUND",
                    "We couldn't find this order in your account."))));
            location = location != null ? location : orders.pickupLocation(orderId).orElse(null);
        }
        var user = jdbc.sql("SELECT email, trim(first_name || ' ' || last_name) AS name FROM app_user WHERE id = :u")
                .param("u", userId).query((rs, n) -> new String[] {rs.getString("email"), rs.getString("name")}).single();
        long id = tickets.insertTicket(userId, false, user[0], user[1], in.category(), in.subject().strip(), order, location);
        return opened(id, userId, in.message(), attachments);
    }

    /** A guest ticket from the contact form; the guest reads it through private links in our emails (D94). */
    @Transactional
    public String openForGuest(String name, String email, NewTicket in, List<Checked> attachments) {
        String order = orderNumber(in.orderNumber());
        Long location = location(in.storeId());
        if (order != null) {
            Optional<Long> orderId = orders.lookup(order, email);
            if (orderId.isEmpty()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Check the order number.",
                        List.of(new FieldErrorDto("orderNumber", "NOT_FOUND",
                                "We couldn't find an order with this number and email.")));
            }
            location = location != null ? location : orders.pickupLocation(orderId.get()).orElse(null);
        }
        long id = tickets.insertTicket(null, true, email.strip(), name.strip(), in.category(), in.subject().strip(),
                order, location);
        opened(id, null, in.message(), attachments);
        return tickets.facts(id, false).number();
    }

    private TicketView opened(long id, Long userId, String message, List<Checked> attachments) {
        tickets.addMessage(id, "CUSTOMER", userId, message, false, attachments);
        tickets.event(id, "OPENED", null, "OPEN", userId);
        Facts t = tickets.facts(id, false);
        tickets.emailReceived(t);
        log.info("Support ticket {} opened ({}; user {})", t.number(), t.category(), userId == null ? "guest" : userId);
        return view(t);
    }

    private static String orderNumber(String raw) {
        return raw == null || raw.isBlank() ? null : raw.strip().toUpperCase(Locale.ROOT);
    }

    private Long location(Long storeId) {
        if (storeId == null) {
            return null;
        }
        if (!tickets.isListedStore(storeId)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choose a store from the list.",
                    List.of(new FieldErrorDto("storeId", "INVALID", "Choose a store from the list.")));
        }
        return storeId;
    }

    // --- reading ---------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public TicketPage list(long userId, int page, int pageSize) {
        List<TicketSummary> items = jdbc.sql("""
                        SELECT ticket_number, subject, category, status, created_at, last_message_at FROM support_ticket
                        WHERE user_id = :u AND NOT guest ORDER BY last_message_at DESC, id DESC LIMIT :limit OFFSET :offset
                        """)
                .param("u", userId).param("limit", pageSize).param("offset", (page - 1L) * pageSize)
                .query((rs, n) -> new TicketSummary(rs.getString("ticket_number"), rs.getString("subject"),
                        rs.getString("category"), rs.getString("status"), rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("last_message_at").toInstant()))
                .list();
        long total = jdbc.sql("SELECT count(*) FROM support_ticket WHERE user_id = :u AND NOT guest").param("u", userId)
                .query(Long.class).single();
        return new TicketPage(items, page, pageSize, total);
    }

    /** This account's ticket id, or 404 (another account's ticket is a 404, never 403). */
    long own(String number, long userId) {
        return jdbc.sql("SELECT id FROM support_ticket WHERE ticket_number = :n AND user_id = :u AND NOT guest")
                .param("n", number.strip().toUpperCase(Locale.ROOT)).param("u", userId).query(Long.class).optional()
                .orElseThrow(() -> ApiException.notFound("Ticket"));
    }

    /** The guest ticket a private link opens, or 404 for an unknown or expired link. */
    long guest(String token) {
        return tickets.byToken(token).orElseThrow(() -> ApiException.notFound("Ticket"));
    }

    @Transactional(readOnly = true)
    public TicketView get(long ticketId) {
        return view(tickets.facts(ticketId, false));
    }

    private TicketView view(Facts t) {
        Map<Long, List<AttachmentView>> files = tickets.attachments(t.id());
        List<MessageView> messages = jdbc.sql("""
                        SELECT m.id, m.author_type, m.body, m.created_at, u.first_name
                        FROM support_message m LEFT JOIN app_user u ON u.id = m.author_id
                        WHERE m.ticket_id = :t AND NOT m.internal ORDER BY m.id
                        """)
                .param("t", t.id())
                .query((rs, n) -> {
                    boolean staff = "STAFF".equals(rs.getString("author_type"));
                    String author = staff ? (rs.getString("first_name") == null ? "Block & Sole" : rs.getString("first_name"))
                            : "You";
                    return new MessageView(rs.getLong("id"), staff, author, rs.getString("body"),
                            rs.getTimestamp("created_at").toInstant(), files.getOrDefault(rs.getLong("id"), List.of()));
                })
                .list();
        var created = jdbc.sql("SELECT created_at FROM support_ticket WHERE id = :t").param("t", t.id())
                .query(java.sql.Timestamp.class).single().toInstant();
        return new TicketView(t.number(), t.subject(), t.category(), t.status(), t.orderNumber(),
                tickets.store(t.locationId()), created, messages, !"CLOSED".equals(t.status()));
    }

    // --- replying --------------------------------------------------------------------------------

    /**
     * The customer's reply. A resolved ticket reopens (D98); a closed one takes no new messages.
     * {@code userId}: the author, or null for a guest.
     */
    @Transactional
    public TicketView reply(long ticketId, Long userId, String message, List<Checked> attachments) {
        Facts t = tickets.facts(ticketId, true);
        if ("CLOSED".equals(t.status())) {
            throw new ApiException(ErrorCode.TICKET_CLOSED,
                    "This ticket is closed. Open a new one and mention " + t.number() + ".");
        }
        tickets.addMessage(t.id(), "CUSTOMER", userId, message, false, attachments);
        tickets.event(t.id(), "CUSTOMER_REPLY", null, null, userId);
        tickets.setStatus(t, "WAITING_ON_US", userId);
        return view(tickets.facts(ticketId, false));
    }

    @Transactional(readOnly = true)
    public Tickets.File attachment(long ticketId, long attachmentId) {
        return tickets.file(ticketId, attachmentId, false);
    }

    // --- housekeeping ----------------------------------------------------------------------------

    /** Closes tickets resolved {@code days} days ago or more (D98). Returns how many closed. */
    @Transactional
    public int autoClose(int days) {
        List<Long> due = jdbc.sql("""
                        SELECT id FROM support_ticket WHERE status = 'RESOLVED' AND resolved_at <= :before
                        ORDER BY id FOR UPDATE SKIP LOCKED
                        """)
                .param("before", java.sql.Timestamp.from(java.time.Instant.now(tickets.clock()).minus(java.time.Duration.ofDays(days))))
                .query(Long.class).list();
        for (long id : due) {
            Facts t = tickets.facts(id, false);
            jdbc.sql("""
                            UPDATE support_ticket SET status = 'CLOSED', closed_at = :now, version = version + 1, updated_at = :now
                            WHERE id = :id
                            """)
                    .param("now", java.sql.Timestamp.from(tickets.clock().instant())).param("id", id).update();
            tickets.event(id, "AUTO_CLOSED", t.status(), "CLOSED", null);
        }
        return due.size();
    }
}
