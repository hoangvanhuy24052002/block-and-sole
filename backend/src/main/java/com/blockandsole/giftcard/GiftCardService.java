package com.blockandsole.giftcard;

import com.blockandsole.notification.EmailContent;
import com.blockandsole.notification.MailSettings;
import com.blockandsole.notification.OutboxService;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import com.blockandsole.shared.i18n.Lang;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gift card balances (spec section 12, D71). A code is 16 characters from a 32-letter alphabet without
 * look-alikes (80 random bits), shown as {@code XXXX-XXXX-XXXX-XXXX}. Only its SHA-256 and last four
 * characters are stored; the code itself exists only in the recipient's email. Every balance change
 * writes a row in the append-only ledger, under a row lock on the card. Codes never appear in logs.
 */
@Service
public class GiftCardService {

    private static final Logger log = LoggerFactory.getLogger(GiftCardService.class);
    /** Every code lookup (balance check or checkout) counts: 30 per 15 minutes per address. */
    public static final com.blockandsole.shared.ratelimit.RateLimiter.Limit LOOKUP_PER_IP =
            new com.blockandsole.shared.ratelimit.RateLimiter.Limit("gift-card-ip", 30, java.time.Duration.ofMinutes(15));
    public static final String LOOKUP_LIMITED = "Too many gift card checks. Try again in 15 minutes.";
    static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final OutboxService outbox;
    private final MailSettings mail;

    GiftCardService(JdbcClient jdbc, OutboxService outbox, MailSettings mail) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.mail = mail;
    }

    // --- codes -----------------------------------------------------------------------------------

    static String newCode() {
        StringBuilder b = new StringBuilder(19);
        for (int i = 0; i < 16; i++) {
            if (i > 0 && i % 4 == 0) {
                b.append('-');
            }
            b.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return b.toString();
    }

    /** The 16 code characters without spaces or dashes, upper case; empty when it cannot be a code. */
    static Optional<String> normalise(String input) {
        if (input == null) {
            return Optional.empty();
        }
        String s = input.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
        if (s.length() != 16) {
            return Optional.empty();
        }
        for (int i = 0; i < s.length(); i++) {
            if (ALPHABET.indexOf(s.charAt(i)) < 0) {
                return Optional.empty();
            }
        }
        return Optional.of(s);
    }

    public static String hash(String normalised) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(normalised.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    // --- reading ---------------------------------------------------------------------------------

    /** A card as checkout and the balance check see it. */
    public record Card(long id, String last4, BigDecimal balance, String status) {
    }

    /** Looks a code up. Empty when no card has it (or it is not shaped like a code). */
    @Transactional(readOnly = true)
    public Optional<Card> find(String code) {
        return normalise(code).flatMap(c -> jdbc.sql("SELECT id, last4, balance, status FROM gift_card WHERE code_hash = :h")
                .param("h", hash(c))
                .query((rs, n) -> new Card(rs.getLong("id"), rs.getString("last4"), rs.getBigDecimal("balance"),
                        rs.getString("status")))
                .optional());
    }

    /**
     * A card that can pay now, or a field error on {@code field}: NOT_FOUND, DISABLED or EMPTY. The
     * caller rate-limits lookups (each one is a guess at a code).
     */
    @Transactional(readOnly = true)
    public Card usable(String code, String field) {
        Card card = find(code).orElseThrow(() -> rejected(field, "NOT_FOUND",
                "We can't find that gift card. Check the code in your email."));
        if (!"ACTIVE".equals(card.status())) {
            throw rejected(field, "DISABLED", "This gift card can't be used. Contact us if you think that's wrong.");
        }
        if (card.balance().signum() == 0) {
            throw rejected(field, "EMPTY", "This gift card has no balance left.");
        }
        return card;
    }

    static ApiException rejected(String field, String code, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message, List.of(new FieldErrorDto(field, code, message)));
    }

    /** What this order currently holds on its gift card: taken minus given back (0 when none). */
    @Transactional(readOnly = true)
    public BigDecimal heldFor(long orderId) {
        return jdbc.sql("SELECT COALESCE(-sum(amount), 0) FROM gift_card_transaction WHERE order_id = :o")
                .param("o", orderId).query(BigDecimal.class).single().setScale(2, RoundingMode.UNNECESSARY);
    }

    @Transactional(readOnly = true)
    public Optional<String> currentLast4(long cardId) {
        return jdbc.sql("SELECT last4 FROM gift_card WHERE id = :id").param("id", current(cardId)).query(String.class).optional();
    }

    /** The card itself, or the newest card that replaced it: where money for it goes now (D143). */
    private long current(long cardId) {
        return jdbc.sql("""
                        WITH RECURSIVE chain (id, step) AS (
                            SELECT CAST(:id AS BIGINT), 0
                            UNION ALL SELECT g.id, c.step + 1 FROM gift_card g JOIN chain c ON g.replaces_id = c.id)
                        SELECT id FROM chain ORDER BY step DESC LIMIT 1
                        """)
                .param("id", cardId).query(Long.class).single();
    }

    // --- issuing ---------------------------------------------------------------------------------

    /**
     * A new card. {@code source} PURCHASE, ADMIN or REISSUE; {@code replacesId} for a reissue (the balance
     * arrives as TRANSFER_IN instead of ISSUE). The code is emailed to the recipient in the caller's
     * transaction and returned only so tests can use it: callers must never log, store or send it elsewhere.
     */
    public record NewCard(BigDecimal amount, String source, String recipientName, String recipientEmail,
                          String senderName, String message, Long replacesId, Long createdBy, String note, Lang lang) {

        public NewCard {
            lang = lang == null ? Lang.EN : lang;
        }

        /** Issued by staff: the email is in English. */
        public NewCard(BigDecimal amount, String source, String recipientName, String recipientEmail,
                       String senderName, String message, Long replacesId, Long createdBy, String note) {
            this(amount, source, recipientName, recipientEmail, senderName, message, replacesId, createdBy, note, Lang.EN);
        }
    }

    public record Issued(long id, String last4, String code) {
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Issued issue(NewCard c) {
        BigDecimal amount = c.amount().setScale(2, RoundingMode.UNNECESSARY);
        String code = newCode();
        String plain = normalise(code).orElseThrow();
        String last4 = plain.substring(12);
        long id = jdbc.sql("""
                        INSERT INTO gift_card (code_hash, last4, initial_amount, balance, source, recipient_name,
                            recipient_email, sender_name, message, replaces_id, created_by)
                        VALUES (:hash, :last4, :amount, :amount, :source, :rname, :remail, :sender, :message, :replaces, :by)
                        RETURNING id
                        """)
                .param("hash", hash(plain)).param("last4", last4).param("amount", amount).param("source", c.source())
                .param("rname", c.recipientName()).param("remail", c.recipientEmail()).param("sender", c.senderName())
                .param("message", c.message()).param("replaces", c.replacesId(), java.sql.Types.BIGINT)
                .param("by", c.createdBy(), java.sql.Types.BIGINT)
                .query(Long.class).single();
        ledger(id, c.replacesId() == null ? "ISSUE" : "TRANSFER_IN", amount, amount, null, c.note(), c.createdBy());
        outbox.enqueueEmail(c.recipientEmail(), giftEmail(c, amount, code));
        log.info("Gift card {} issued ({}, {})", id, c.source(), amount);
        return new Issued(id, last4, code);
    }

    /** In the buyer's language for a purchase (D110); staff-issued cards are in English. */
    private EmailContent giftEmail(NewCard c, BigDecimal amount, String code) {
        Lang l = c.lang();
        String from = c.senderName() == null || c.senderName().isBlank() ? "Block & Sole" : c.senderName().trim();
        List<String> paragraphs = new ArrayList<>();
        paragraphs.add(l.t(from + " sent you a " + l.money(amount) + " Block & Sole gift card.",
                from + " vous a offert une carte-cadeau Block & Sole de " + l.money(amount) + "."));
        if (c.message() != null && !c.message().isBlank()) {
            paragraphs.add(l.t("Their message: “", "Son message : « ") + c.message().trim() + l.t("”", " »"));
        }
        paragraphs.add(l.t("Your gift card code: ", "Code de votre carte-cadeau : ") + code);
        paragraphs.add(l.t("Enter the code at checkout, under Gift card. You can use it over several orders until the balance runs out.",
                "Entrez le code au paiement, sous Carte-cadeau. Vous pouvez l’utiliser sur plusieurs commandes jusqu’à épuisement du solde."));
        return new EmailContent(l.t(from + " sent you a Block & Sole gift card", from + " vous a offert une carte-cadeau Block & Sole"),
                EmailContent.hi(l, c.recipientName().trim()),
                paragraphs, l.t("Start shopping", "Commencer à magasiner"), mail.link(l, "/"),
                l.t("Keep this email: the code is the card. Gift cards don't expire, can't be exchanged for cash and are final sale. "
                                + "Check the balance any time at " + mail.link(l, "/gift-cards/balance") + ".",
                        "Gardez ce courriel : le code est la carte. Les cartes-cadeaux n’expirent pas, ne sont pas échangeables "
                                + "contre de l’argent et sont des ventes finales. Vérifiez le solde en tout temps à "
                                + mail.link(l, "/gift-cards/balance") + "."), l);
    }

    // --- balance changes (caller's transaction; each locks the card) -------------------------------

    /** Takes {@code amount} for an order. The balance must still cover it (it may have changed since the quote). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void redeem(long cardId, BigDecimal amount, long orderId) {
        CardLock card = lock(cardId);
        if (!"ACTIVE".equals(card.status()) || card.balance().compareTo(amount) < 0) {
            throw new ApiException(ErrorCode.CHECKOUT_CHANGED,
                    "Your gift card balance changed. Review the total and try again.");
        }
        BigDecimal after = card.balance().subtract(amount);
        setBalance(cardId, after);
        ledger(cardId, "REDEEM", amount.negate(), after, orderId, null, null);
    }

    /** Gives back everything the order still holds (it expired or was cancelled before payment). */
    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal release(long orderId, String note) {
        return giveBack(orderId, heldFor(orderId), "RELEASE", note, null);
    }

    /** A refund (part or all of what the order holds) back to its gift card, or to the card that replaced it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void refund(long orderId, BigDecimal amount, String note, Long userId) {
        BigDecimal held = heldFor(orderId);
        if (amount.compareTo(held) > 0) {
            throw new IllegalStateException("Refund of " + amount + " exceeds the " + held + " order " + orderId + " holds");
        }
        giveBack(orderId, amount, "REFUND", note, userId);
    }

    private BigDecimal giveBack(long orderId, BigDecimal amount, String kind, String note, Long userId) {
        if (amount.signum() <= 0) {
            return BigDecimal.ZERO.setScale(2);
        }
        Long cardId = jdbc.sql("SELECT gift_card_id FROM customer_order WHERE id = :o").param("o", orderId)
                .query(Long.class).optional().orElse(null);
        if (cardId == null) {
            throw new IllegalStateException("Order " + orderId + " has no gift card");
        }
        // A replaced card is disabled for good: the money goes to its replacement. Looked up again under the lock,
        // because the card may be replaced at this moment.
        long to = current(cardId);
        CardLock card = lock(to);
        while (current(to) != to) {
            to = current(to);
            card = lock(to);
        }
        BigDecimal after = card.balance().add(amount);
        setBalance(to, after);
        ledger(to, kind, amount, after, orderId, note, userId);
        return amount;
    }

    record CardLock(long id, BigDecimal balance, String status) {
    }

    CardLock lock(long cardId) {
        return jdbc.sql("SELECT id, balance, status FROM gift_card WHERE id = :id FOR UPDATE").param("id", cardId)
                .query((rs, n) -> new CardLock(rs.getLong("id"), rs.getBigDecimal("balance"), rs.getString("status")))
                .single();
    }

    void setBalance(long cardId, BigDecimal balance) {
        jdbc.sql("UPDATE gift_card SET balance = :b, version = version + 1, updated_at = now() WHERE id = :id")
                .param("b", balance).param("id", cardId).update();
    }

    void ledger(long cardId, String kind, BigDecimal amount, BigDecimal after, Long orderId, String note, Long userId) {
        jdbc.sql("""
                        INSERT INTO gift_card_transaction (gift_card_id, kind, amount, balance_after, order_id, note, user_id)
                        VALUES (:c, :k, :a, :after, :o, :note, :u)
                        """)
                .param("c", cardId).param("k", kind).param("a", amount).param("after", after)
                .param("o", orderId, java.sql.Types.BIGINT).param("note", note).param("u", userId, java.sql.Types.BIGINT)
                .update();
    }

    public static String money(BigDecimal amount) {
        return "$" + amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
