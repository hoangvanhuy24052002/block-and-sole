package com.blockandsole.customer;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.auth.AuthService;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import com.blockandsole.shared.i18n.Lang;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deletes the signed-in customer's account at once (D113), after the password and the word DELETE.
 *
 * <ul>
 *   <li>Removed: sign-in, sessions, addresses, wishlist, bag, reminders, draw entries not yet drawn, notifications
 *       and their settings, marketing subscription, points balance and profile.</li>
 *   <li>Kept for 7 years (tax records) with name, email, phone and street address replaced: orders, invoices,
 *       refunds, returns and gift card purchases. Support tickets keep the conversation without the contact details.</li>
 *   <li>Reviews stay, shown as "Former customer". Consent history keeps only a hash of the address.</li>
 *   <li>Refused while an order is unpaid, being prepared or on its way, or a return is open. Staff cannot delete
 *       their own account.</li>
 * </ul>
 * The audit entry ({@code account.delete}) holds no personal details.
 */
@Service
public class AccountDeletionService {

    private static final Logger log = LoggerFactory.getLogger(AccountDeletionService.class);

    static final String CONFIRM_WORD = "DELETE";
    static final String PLACEHOLDER_NAME = "Former";
    static final String PLACEHOLDER_LAST = "customer";
    static final String PLACEHOLDER_STREET = "Removed";

    /** Orders in these states are still in progress: unpaid, being prepared or on their way. */
    private static final List<String> ORDER_IN_PROGRESS = List.of("AWAITING_PAYMENT", "CONFIRMED", "PROCESSING",
            "PACKED", "SHIPPED", "OUT_FOR_DELIVERY", "READY_FOR_PICKUP");
    private static final List<String> RETURN_OPEN = List.of("REQUESTED", "APPROVED", "RECEIVED");

    private final JdbcClient jdbc;
    private final AuthService auth;
    private final AuditService audit;

    AccountDeletionService(JdbcClient jdbc, AuthService auth, AuditService audit) {
        this.jdbc = jdbc;
        this.auth = auth;
        this.audit = audit;
    }

    /** What stands in the way of deleting the account now; empty when it can go. Shown before asking. */
    @Transactional(readOnly = true)
    public Blockers blockers(long userId) {
        List<String> orders = jdbc.sql("""
                SELECT order_number FROM customer_order WHERE user_id = :u AND status IN (:states) ORDER BY created_at""")
                .param("u", userId).param("states", ORDER_IN_PROGRESS).query(String.class).list();
        List<String> returns = jdbc.sql("""
                SELECT return_number FROM return_request WHERE user_id = :u AND status IN (:states) ORDER BY created_at""")
                .param("u", userId).param("states", RETURN_OPEN).query(String.class).list();
        return new Blockers(auth.isStaff(userId), orders, returns);
    }

    public record Blockers(boolean staff, List<String> orders, List<String> returns) {
        public boolean any() {
            return staff || !orders.isEmpty() || !returns.isEmpty();
        }
    }

    @Transactional
    public void delete(long userId, String password, String confirm) {
        Lang l = Lang.ofRequest();
        if (!CONFIRM_WORD.equals(confirm == null ? null : confirm.strip())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, l.t("Some fields are not valid.", "Certains champs ne sont pas valides."),
                    List.of(new FieldErrorDto("confirm", "Mismatch", l.t("Type DELETE to confirm.", "Tapez DELETE pour confirmer."))));
        }
        auth.confirmPassword(userId, password);
        Blockers blockers = blockers(userId);
        if (blockers.staff()) {
            throw new ApiException(ErrorCode.ACCESS_DENIED, l.t(
                    "Staff accounts can't be deleted here. Ask an administrator to remove your access.",
                    "Les comptes employés ne peuvent pas être supprimés ici. Demandez à un administrateur de retirer votre accès."));
        }
        if (blockers.any()) {
            List<String> parts = new ArrayList<>();
            if (!blockers.orders().isEmpty()) {
                parts.add(l.t("orders in progress: ", "commandes en cours : ") + String.join(", ", blockers.orders()));
            }
            if (!blockers.returns().isEmpty()) {
                parts.add(l.t("open returns: ", "retours ouverts : ") + String.join(", ", blockers.returns()));
            }
            throw new ApiException(ErrorCode.ACCOUNT_DELETE_BLOCKED, l.t(
                    "Your account can be deleted once these are finished: ",
                    "Votre compte pourra être supprimé une fois ces éléments terminés : ") + String.join("; ", parts) + ".");
        }

        Map<String, Integer> counts = new java.util.LinkedHashMap<>();
        // Gone entirely.
        counts.put("addresses", del("DELETE FROM user_address WHERE user_id = :u", userId));
        counts.put("wishlists", del("DELETE FROM wishlist WHERE user_id = :u", userId));
        counts.put("bags", del("DELETE FROM cart WHERE user_id = :u", userId));
        counts.put("reminders", del("DELETE FROM stock_alert WHERE user_id = :u", userId));
        counts.put("drawEntries", del("DELETE FROM draw_entry WHERE user_id = :u AND status IN ('ENTERED', 'WITHDRAWN')", userId));
        counts.put("notifications", del("DELETE FROM notification WHERE user_id = :u", userId));
        del("DELETE FROM notification_preference WHERE user_id = :u", userId);
        del("DELETE FROM customer_note WHERE user_id = :u", userId);
        del("DELETE FROM customer_profile WHERE user_id = :u", userId);
        // Points: the balance goes; the ledger stays tied only to the empty placeholder account.
        jdbc.sql("UPDATE loyalty_account SET balance = 0, updated_at = now() WHERE user_id = :u").param("u", userId).update();

        // Marketing: consent history keeps a hash of the address, then the subscription goes.
        for (Map<String, Object> event : jdbc.sql("""
                SELECT e.id, e.email FROM consent_event e JOIN subscriber s ON s.id = e.subscriber_id WHERE s.user_id = :u""")
                .param("u", userId).query().listOfRows()) {
            jdbc.sql("UPDATE consent_event SET email = :hash WHERE id = :id")
                    .param("hash", "sha256:" + sha256((String) event.get("email"))).param("id", event.get("id")).update();
        }
        counts.put("subscriptions", del("DELETE FROM subscriber WHERE user_id = :u", userId));

        // Kept as records, without the person.
        counts.put("orders", jdbc.sql("""
                UPDATE customer_order
                   SET email = 'deleted@deleted.invalid', first_name = :first, last_name = :last, phone = NULL,
                       ship_line1 = CASE WHEN ship_line1 IS NULL THEN NULL ELSE :street END, ship_line2 = NULL,
                       ship_city = CASE WHEN ship_city IS NULL THEN NULL ELSE :street END,
                       ship_postal_code = left(ship_postal_code, 3), updated_at = now()
                 WHERE user_id = :u""")
                .param("first", PLACEHOLDER_NAME).param("last", PLACEHOLDER_LAST).param("street", PLACEHOLDER_STREET)
                .param("u", userId).update());
        jdbc.sql("""
                UPDATE gift_card_purchase SET buyer_name = :name, buyer_email = 'deleted@deleted.invalid'
                 WHERE user_id = :u""")
                .param("name", PLACEHOLDER_NAME + " " + PLACEHOLDER_LAST).param("u", userId).update();
        counts.put("supportTickets", jdbc.sql("""
                UPDATE support_ticket SET name = :name, email = 'deleted@deleted.invalid', updated_at = now()
                 WHERE user_id = :u""")
                .param("name", PLACEHOLDER_NAME + " " + PLACEHOLDER_LAST).param("u", userId).update());
        counts.put("reviews", jdbc.sql("""
                UPDATE product_review SET author_name = :name, author_deleted = TRUE WHERE user_id = :u""")
                .param("name", PLACEHOLDER_NAME + " " + PLACEHOLDER_LAST).param("u", userId).update());

        auth.closeAccount(userId);
        audit.record(userId, new Change("account.delete", "account", userId,
                "Customer deleted their account", null, counts));
        log.info("Account {} deleted by its owner", userId);
    }

    private int del(String sql, long userId) {
        return jdbc.sql(sql).param("u", userId).update();
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.toLowerCase(java.util.Locale.ROOT).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
