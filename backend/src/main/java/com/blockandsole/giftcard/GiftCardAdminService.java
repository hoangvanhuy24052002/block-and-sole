package com.blockandsole.giftcard;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.giftcard.GiftCardAdminApi.Detail;
import com.blockandsole.giftcard.GiftCardAdminApi.Entry;
import com.blockandsole.giftcard.GiftCardAdminApi.IssueInput;
import com.blockandsole.giftcard.GiftCardAdminApi.Page;
import com.blockandsole.giftcard.GiftCardAdminApi.ReasonInput;
import com.blockandsole.giftcard.GiftCardAdminApi.ReissueInput;
import com.blockandsole.giftcard.GiftCardAdminApi.Row;
import com.blockandsole.giftcard.GiftCardAdminApi.Summary;
import com.blockandsole.giftcard.GiftCardService.NewCard;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gift cards for staff with {@code pricing.manage} (D71): list, ledger, issue, disable, enable and reissue.
 * Every change is audited without the code; codes are never shown to staff.
 */
@Service
public class GiftCardAdminService {

    private final JdbcClient jdbc;
    private final GiftCardService cards;
    private final AuditService audit;

    GiftCardAdminService(JdbcClient jdbc, GiftCardService cards, AuditService audit) {
        this.jdbc = jdbc;
        this.cards = cards;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public Page<Row> list(String q, String status, int page, int pageSize) {
        int size = Math.max(1, Math.min(pageSize, 100));
        int p = Math.max(1, page);
        String query = q == null ? "" : q.trim();
        String where = """
                (:status::TEXT IS NULL OR g.status = :status)
                AND (:q = '' OR g.last4 = upper(:q) OR lower(g.recipient_email) LIKE :like OR lower(g.recipient_name) LIKE :like
                     OR gp.purchase_number = upper(:q))
                """;
        String statusParam = status == null || status.isBlank() ? null : status.toUpperCase(Locale.ROOT);
        String like = "%" + query.toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        long total = jdbc.sql("SELECT count(*) FROM gift_card g LEFT JOIN gift_card_purchase gp ON gp.gift_card_id = g.id WHERE " + where)
                .param("status", statusParam).param("q", query).param("like", like).query(Long.class).single();
        List<Row> rows = jdbc.sql("""
                        SELECT g.id, g.last4, g.status, g.source, g.initial_amount, g.balance, g.recipient_name, g.recipient_email,
                               gp.purchase_number, g.created_at
                        FROM gift_card g LEFT JOIN gift_card_purchase gp ON gp.gift_card_id = g.id
                        WHERE """ + where + " ORDER BY g.created_at DESC, g.id DESC LIMIT :limit OFFSET :offset")
                .param("status", statusParam).param("q", query).param("like", like)
                .param("limit", size).param("offset", (p - 1L) * size)
                .query((rs, n) -> new Row(rs.getLong("id"), rs.getString("last4"), rs.getString("status"), rs.getString("source"),
                        rs.getBigDecimal("initial_amount"), rs.getBigDecimal("balance"), rs.getString("recipient_name"),
                        rs.getString("recipient_email"), rs.getString("purchase_number"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
        return new Page<>(rows, p, size, total);
    }

    @Transactional(readOnly = true)
    public Summary summary() {
        return jdbc.sql("""
                        SELECT count(*) FILTER (WHERE status = 'ACTIVE' AND balance > 0) AS active,
                               COALESCE(sum(balance), 0) AS outstanding FROM gift_card
                        """)
                .query((rs, n) -> new Summary(rs.getLong("active"), rs.getBigDecimal("outstanding").setScale(2, RoundingMode.UNNECESSARY)))
                .single();
    }

    @Transactional(readOnly = true)
    public Detail detail(long id) {
        List<Entry> ledger = jdbc.sql("""
                        SELECT t.id, t.kind, t.amount, t.balance_after, o.order_number, t.note, t.created_at,
                               u.first_name || ' ' || u.last_name AS by
                        FROM gift_card_transaction t
                        LEFT JOIN customer_order o ON o.id = t.order_id
                        LEFT JOIN app_user u ON u.id = t.user_id
                        WHERE t.gift_card_id = :id ORDER BY t.id DESC
                        """)
                .param("id", id)
                .query((rs, n) -> new Entry(rs.getLong("id"), rs.getString("kind"), rs.getBigDecimal("amount"),
                        rs.getBigDecimal("balance_after"), rs.getString("order_number"), rs.getString("note"),
                        rs.getString("by"), rs.getTimestamp("created_at").toInstant()))
                .list();
        return jdbc.sql("""
                        SELECT g.*, gp.purchase_number, gp.buyer_email, old.last4 AS replaces_last4,
                               nxt.id AS replaced_by_id, nxt.last4 AS replaced_by_last4,
                               u.first_name || ' ' || u.last_name AS created_by_name
                        FROM gift_card g
                        LEFT JOIN gift_card_purchase gp ON gp.gift_card_id = g.id
                        LEFT JOIN gift_card old ON old.id = g.replaces_id
                        LEFT JOIN gift_card nxt ON nxt.replaces_id = g.id
                        LEFT JOIN app_user u ON u.id = g.created_by
                        WHERE g.id = :id
                        """)
                .param("id", id)
                .query((rs, n) -> new Detail(rs.getLong("id"), rs.getString("last4"), rs.getString("status"),
                        rs.getString("status_reason"), rs.getString("source"), rs.getBigDecimal("initial_amount"),
                        rs.getBigDecimal("balance"), rs.getString("currency"), rs.getString("recipient_name"),
                        rs.getString("recipient_email"), rs.getString("sender_name"), rs.getString("message"),
                        rs.getString("purchase_number"), rs.getString("buyer_email"), (Long) rs.getObject("replaces_id"),
                        rs.getString("replaces_last4"), (Long) rs.getObject("replaced_by_id"),
                        rs.getString("replaced_by_last4"), rs.getString("created_by_name"),
                        rs.getTimestamp("created_at").toInstant(), rs.getLong("version"), ledger))
                .optional()
                .orElseThrow(() -> ApiException.notFound("Gift card"));
    }

    @Transactional
    public Detail issue(IssueInput in, long actorId) {
        List<FieldErrorDto> errors = new ArrayList<>();
        GiftCardPurchaseService.plain(errors, "recipientName", in.recipientName());
        GiftCardPurchaseService.plain(errors, "message", in.message());
        GiftCardPurchaseService.plain(errors, "reason", in.reason());
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, errors.get(0).message(), errors);
        }
        BigDecimal amount = in.amount().setScale(2, RoundingMode.UNNECESSARY);
        GiftCardService.Issued issued = cards.issue(new NewCard(amount, "ADMIN", in.recipientName().trim(),
                in.recipientEmail().trim(), null, blank(in.message()), null, actorId, in.reason().trim()));
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("amount", amount);
        after.put("last4", issued.last4());
        after.put("reason", in.reason().trim());
        audit.record(actorId, new Change("gift-card.issue", "gift-card", issued.id(),
                "Issued gift card ending " + issued.last4() + " for " + GiftCardService.money(amount), null, after));
        return detail(issued.id());
    }

    @Transactional
    public Detail disable(long id, ReasonInput in, long actorId) {
        Locked g = lockChecked(id, in.version());
        if (!"ACTIVE".equals(g.status())) {
            throw new ApiException(ErrorCode.CONFLICT, "This gift card is already disabled.");
        }
        jdbc.sql("UPDATE gift_card SET status = 'DISABLED', status_reason = :r, version = version + 1, updated_at = now() WHERE id = :id")
                .param("r", in.reason().trim()).param("id", id).update();
        audit.record(actorId, new Change("gift-card.disable", "gift-card", id, "Disabled gift card ending " + g.last4(),
                Map.of("status", "ACTIVE"), Map.of("status", "DISABLED", "reason", in.reason().trim())));
        return detail(id);
    }

    @Transactional
    public Detail enable(long id, long version, long actorId) {
        Locked g = lockChecked(id, version);
        if ("ACTIVE".equals(g.status())) {
            throw new ApiException(ErrorCode.CONFLICT, "This gift card is already active.");
        }
        boolean replaced = jdbc.sql("SELECT EXISTS (SELECT 1 FROM gift_card WHERE replaces_id = :id)").param("id", id)
                .query(Boolean.class).single();
        if (replaced) {
            throw new ApiException(ErrorCode.CONFLICT, "This card was replaced by a new one, so it stays disabled.");
        }
        jdbc.sql("UPDATE gift_card SET status = 'ACTIVE', status_reason = NULL, version = version + 1, updated_at = now() WHERE id = :id")
                .param("id", id).update();
        audit.record(actorId, new Change("gift-card.enable", "gift-card", id, "Enabled gift card ending " + g.last4(),
                Map.of("status", "DISABLED"), Map.of("status", "ACTIVE")));
        return detail(id);
    }

    /** Disables the card and moves its whole balance to a new one, emailed to the recipient. */
    @Transactional
    public Detail reissue(long id, ReissueInput in, long actorId) {
        Locked g = lockChecked(id, in.version());
        boolean replaced = jdbc.sql("SELECT EXISTS (SELECT 1 FROM gift_card WHERE replaces_id = :id)").param("id", id)
                .query(Boolean.class).single();
        if (replaced) {
            throw new ApiException(ErrorCode.CONFLICT, "This card was already replaced.");
        }
        GiftCardService.CardLock lock = cards.lock(id);
        if (lock.balance().signum() == 0) {
            throw new ApiException(ErrorCode.CONFLICT, "This card has no balance to move to a new card.");
        }
        List<FieldErrorDto> errors = new ArrayList<>();
        GiftCardPurchaseService.plain(errors, "recipientName", in.recipientName());
        GiftCardPurchaseService.plain(errors, "reason", in.reason());
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, errors.get(0).message(), errors);
        }
        record Old(String recipientName, String recipientEmail, String senderName, String message) {
        }
        Old old = jdbc.sql("SELECT recipient_name, recipient_email, sender_name, message FROM gift_card WHERE id = :id")
                .param("id", id)
                .query((rs, n) -> new Old(rs.getString("recipient_name"), rs.getString("recipient_email"),
                        rs.getString("sender_name"), rs.getString("message")))
                .single();
        String name = blank(in.recipientName()) == null ? old.recipientName() : in.recipientName().trim();
        String email = blank(in.recipientEmail()) == null ? old.recipientEmail() : in.recipientEmail().trim();
        BigDecimal amount = lock.balance();
        String reason = in.reason().trim();
        cards.setBalance(id, BigDecimal.ZERO.setScale(2));
        cards.ledger(id, "TRANSFER_OUT", amount.negate(), BigDecimal.ZERO.setScale(2), null, "Moved to a new card: " + reason, actorId);
        jdbc.sql("UPDATE gift_card SET status = 'DISABLED', status_reason = :r, version = version + 1, updated_at = now() WHERE id = :id")
                .param("r", "Replaced by a new card: " + reason).param("id", id).update();
        GiftCardService.Issued issued = cards.issue(new NewCard(amount, "REISSUE", name, email, old.senderName(), old.message(),
                id, actorId, "Moved from the card ending " + g.last4() + ": " + reason));
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("amount", amount);
        after.put("newLast4", issued.last4());
        after.put("reason", reason);
        audit.record(actorId, new Change("gift-card.reissue", "gift-card", id,
                "Moved " + GiftCardService.money(amount) + " from the card ending " + g.last4() + " to a new card ending "
                        + issued.last4(), Map.of("status", g.status(), "balance", amount), after));
        return detail(issued.id());
    }

    record Locked(long id, String last4, String status, long version) {
    }

    private Locked lockChecked(long id, long version) {
        Locked g = jdbc.sql("SELECT id, last4, status, version FROM gift_card WHERE id = :id FOR UPDATE").param("id", id)
                .query((rs, n) -> new Locked(rs.getLong("id"), rs.getString("last4"), rs.getString("status"), rs.getLong("version")))
                .optional().orElseThrow(() -> ApiException.notFound("Gift card"));
        if (g.version() != version) {
            throw new ApiException(ErrorCode.STALE_VERSION, "Someone else changed this gift card. Reload and try again.");
        }
        return g;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

}
