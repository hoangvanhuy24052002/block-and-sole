package com.blockandsole.giftcard;

import com.blockandsole.shared.i18n.Lang;
import com.blockandsole.giftcard.GiftCardApi.Options;
import com.blockandsole.giftcard.GiftCardApi.PurchaseRequest;
import com.blockandsole.giftcard.GiftCardApi.PurchaseStart;
import com.blockandsole.giftcard.GiftCardApi.PurchaseView;
import com.blockandsole.giftcard.GiftCardService.NewCard;
import com.blockandsole.notification.EmailContent;
import com.blockandsole.notification.MailSettings;
import com.blockandsole.notification.OutboxService;
import com.blockandsole.payment.PaymentProvider;
import com.blockandsole.payment.PaymentProviderException;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Selling e-gift cards online (D71). The buyer pays by card only and pays no tax: a gift card is a way to
 * pay, so tax is charged when it is spent. Only a verified webhook or a server-side check with the provider
 * marks a purchase paid; that issues the card and emails the code to the recipient in one transaction.
 * Provider calls run outside database transactions. Purchases are final sale.
 */
@Service
public class GiftCardPurchaseService {

    private static final Logger log = LoggerFactory.getLogger(GiftCardPurchaseService.class);
    public static final List<Integer> PRESETS = List.of(25, 50, 100, 150, 200);
    public static final int MIN = 10;
    public static final int MAX = 500;
    private static final String NUMBER_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final PaymentProvider provider;
    private final GiftCardService cards;
    private final OutboxService outbox;
    private final MailSettings mail;
    private final TransactionTemplate tx;
    private final Clock clock;

    GiftCardPurchaseService(JdbcClient jdbc, PaymentProvider provider, GiftCardService cards, OutboxService outbox,
                            MailSettings mail, TransactionTemplate tx, Clock clock) {
        this.jdbc = jdbc;
        this.provider = provider;
        this.cards = cards;
        this.outbox = outbox;
        this.mail = mail;
        this.tx = tx;
        this.clock = clock;
    }

    public Options options() {
        return new Options(PRESETS, MIN, MAX, provider.configured());
    }

    record Row(long id, String number, String status, String paymentStatus, BigDecimal amount, String currency,
               String buyerEmail, String recipientName, String recipientEmail, String providerRef, Instant paidAt) {
    }

    private static final String COLUMNS = "id, purchase_number, status, payment_status, amount, currency, buyer_email, "
            + "recipient_name, recipient_email, provider_ref, paid_at";

    private static Row row(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp paid = rs.getTimestamp("paid_at");
        return new Row(rs.getLong("id"), rs.getString("purchase_number"), rs.getString("status"),
                rs.getString("payment_status"), rs.getBigDecimal("amount"), rs.getString("currency"),
                rs.getString("buyer_email"), rs.getString("recipient_name"), rs.getString("recipient_email"),
                rs.getString("provider_ref"), paid == null ? null : paid.toInstant());
    }

    /**
     * Records the purchase and starts its payment. The same {@code requestKey} always returns the same purchase
     * and payment, so a double-click charges once.
     */
    public PurchaseStart start(String requestKey, Long userId, PurchaseRequest r) {
        if (!provider.configured()) {
            throw new ApiException(ErrorCode.PAYMENTS_UNAVAILABLE, "Online payment isn't available right now.");
        }
        String keyHash = GiftCardService.hash(requestKey);
        // The same key with other details is refused: that purchase would go to the old recipient (D143).
        String detailsHash = GiftCardService.hash(r.toString());
        Optional<Row> existing = byKey(keyHash, detailsHash);
        Row purchase;
        if (existing.isPresent()) {
            purchase = existing.get();
        } else {
            BigDecimal amount = validate(r);
            try {
                purchase = tx.execute(s -> insert(keyHash, detailsHash, userId, r, amount));
            } catch (DuplicateKeyException e) {
                purchase = byKey(keyHash, detailsHash).orElseThrow(() -> e);
            }
        }
        if (purchase == null) {
            throw new IllegalStateException("Purchase was not saved");
        }
        if ("PAID".equals(purchase.status())) {
            return new PurchaseStart(purchase.number(), null, provider.publishableKey(), purchase.amount(), purchase.currency());
        }
        try {
            String secret;
            if (purchase.providerRef() == null) {
                PaymentProvider.Started started = provider.start(purchase.number(), purchase.amount(), purchase.currency(),
                        purchase.buyerEmail());
                jdbc.sql("UPDATE gift_card_purchase SET provider = :p, provider_ref = :ref WHERE id = :id AND provider_ref IS NULL")
                        .param("p", provider.name()).param("ref", started.providerRef()).param("id", purchase.id()).update();
                secret = started.clientSecret();
            } else {
                secret = provider.clientSecret(purchase.providerRef());
            }
            return new PurchaseStart(purchase.number(), secret, provider.publishableKey(), purchase.amount(), purchase.currency());
        } catch (PaymentProviderException e) {
            log.warn("Could not start payment for gift card purchase {}: {}", purchase.number(), com.blockandsole.shared.error.LogSafe.of(e));
            throw new ApiException(ErrorCode.PAYMENTS_UNAVAILABLE, "We couldn't reach our payment provider. Try again in a moment.");
        }
    }

    static BigDecimal validate(PurchaseRequest r) {
        List<FieldErrorDto> errors = new ArrayList<>();
        BigDecimal amount = r.amount();
        if (amount.stripTrailingZeros().scale() > 0 || amount.compareTo(BigDecimal.valueOf(MIN)) < 0
                || amount.compareTo(BigDecimal.valueOf(MAX)) > 0) {
            errors.add(new FieldErrorDto("amount", "INVALID", "Choose a whole-dollar amount from $" + MIN + " to $" + MAX + "."));
        }
        plain(errors, "recipientName", r.recipientName());
        plain(errors, "senderName", r.senderName());
        plain(errors, "message", r.message());
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, errors.get(0).message(), errors);
        }
        return amount.setScale(2, RoundingMode.UNNECESSARY);
    }

    static void plain(List<FieldErrorDto> errors, String field, String value) {
        if (value != null && (value.indexOf('<') >= 0 || value.indexOf('>') >= 0)) {
            errors.add(new FieldErrorDto(field, "INVALID", "Use plain text only (no < or >)."));
        }
    }

    private Row insert(String keyHash, String detailsHash, Long userId, PurchaseRequest r, BigDecimal amount) {
        String message = r.message() == null || r.message().isBlank() ? null : r.message().trim();
        long id = jdbc.sql("""
                        INSERT INTO gift_card_purchase (purchase_number, request_key_hash, user_id, buyer_name, buyer_email,
                            recipient_name, recipient_email, message, amount, locale, details_hash)
                        VALUES (:number, :key, :user, :buyer, :buyerEmail, :rname, :remail, :message, :amount, :locale, :details)
                        RETURNING id
                        """)
                .param("number", newNumber()).param("key", keyHash).param("user", userId, java.sql.Types.BIGINT)
                .param("buyer", r.senderName().trim()).param("buyerEmail", r.buyerEmail().trim())
                .param("rname", r.recipientName().trim()).param("remail", r.recipientEmail().trim())
                .param("message", message).param("amount", amount).param("details", detailsHash)
                .param("locale", com.blockandsole.shared.i18n.Lang.ofRequest().code())
                .query(Long.class).single();
        log.info("Gift card purchase {} started ({})", id, amount);
        return byId(id);
    }

    private Optional<Row> byKey(String keyHash, String detailsHash) {
        boolean changed = jdbc.sql("SELECT EXISTS (SELECT 1 FROM gift_card_purchase WHERE request_key_hash = :k AND details_hash <> :d)")
                .param("k", keyHash).param("d", detailsHash).query(Boolean.class).single();
        if (changed) {
            throw new ApiException(ErrorCode.CHECKOUT_CHANGED, "Your details changed. Continue to payment again.");
        }
        return jdbc.sql("SELECT " + COLUMNS + " FROM gift_card_purchase WHERE request_key_hash = :k").param("k", keyHash)
                .query((rs, n) -> row(rs)).optional();
    }

    private Row byId(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM gift_card_purchase WHERE id = :id").param("id", id)
                .query((rs, n) -> row(rs)).single();
    }

    /**
     * After paying: the browser proves it started this purchase with its request key; the server checks
     * with the provider (harmless to repeat) and returns the purchase.
     */
    public PurchaseView confirm(String number, String requestKey) {
        Row purchase = jdbc.sql("SELECT " + COLUMNS + " FROM gift_card_purchase WHERE purchase_number = :n AND request_key_hash = :k")
                .param("n", number).param("k", GiftCardService.hash(requestKey))
                .query((rs, n) -> row(rs)).optional()
                .orElseThrow(() -> ApiException.notFound("Gift card purchase"));
        if (!"PAID".equals(purchase.status()) && purchase.providerRef() != null) {
            try {
                markPaidIfProviderSaysSo(purchase);
            } catch (PaymentProviderException e) {
                log.warn("Server-side payment check failed for gift card purchase {}: {}", purchase.number(), com.blockandsole.shared.error.LogSafe.of(e));
            }
            purchase = byId(purchase.id());
        }
        return new PurchaseView(purchase.number(), purchase.status(), purchase.paymentStatus(), purchase.amount(),
                purchase.currency(), purchase.recipientName(), mask(purchase.recipientEmail()), purchase.paidAt());
    }

    private boolean markPaidIfProviderSaysSo(Row purchase) {
        PaymentProvider.Status status = provider.status(purchase.providerRef());
        if (!"SUCCEEDED".equals(status.state())) {
            return false;
        }
        if (status.amount().compareTo(purchase.amount()) != 0) {
            log.error("Payment {} amount {} does not match gift card purchase {}", purchase.providerRef(), status.amount(),
                    purchase.number());
            return false;
        }
        // Called from inside this class, so @Transactional on markPaid does not apply: open the transaction here.
        return Boolean.TRUE.equals(tx.execute(s -> markPaid(purchase.providerRef())));
    }

    /**
     * Asks the provider about purchases of the last three days that are still unpaid after 15 minutes, in case
     * the buyer paid, left, and no webhook got through (D142). Most of them were simply abandoned, so each run
     * takes a random few: none can keep the others waiting. Returns how many turned out to be paid.
     */
    public int checkUnpaid() {
        if (!provider.configured()) {
            return 0;
        }
        Instant now = clock.instant();
        List<Row> unpaid = jdbc.sql("SELECT " + COLUMNS + """
                         FROM gift_card_purchase
                        WHERE status = 'AWAITING_PAYMENT' AND provider_ref IS NOT NULL
                          AND created_at BETWEEN :from AND :to ORDER BY random() LIMIT 50
                        """)
                .param("from", Timestamp.from(now.minus(Duration.ofDays(3))))
                .param("to", Timestamp.from(now.minus(Duration.ofMinutes(15))))
                .query((rs, n) -> row(rs)).list();
        int paid = 0;
        for (Row purchase : unpaid) {
            try {
                if (markPaidIfProviderSaysSo(purchase)) {
                    paid++;
                }
            } catch (PaymentProviderException e) {
                log.warn("Checking unpaid gift card purchases stopped at {}: {}", purchase.number(), com.blockandsole.shared.error.LogSafe.of(e));
                break; // the provider is probably down: the next run tries again
            }
        }
        if (paid > 0) {
            log.warn("{} gift card purchase(s) were paid without a webhook getting through", paid);
        }
        return paid;
    }

    static String mask(String email) {
        int at = email.indexOf('@');
        if (at <= 0) {
            return "•••";
        }
        return email.charAt(0) + "•••" + email.substring(at);
    }

    /**
     * The provider says a payment succeeded. Returns false when it is not a gift card purchase (an order's
     * payment). Issues the card and queues both emails once; repeats are harmless.
     */
    @Transactional
    public boolean markPaid(String providerRef) {
        Optional<Row> found = jdbc.sql("SELECT " + COLUMNS + " FROM gift_card_purchase WHERE provider_ref = :ref FOR UPDATE")
                .param("ref", providerRef).query((rs, n) -> row(rs)).optional();
        if (found.isEmpty()) {
            return false;
        }
        Row p = found.get();
        if ("PAID".equals(p.status())) {
            return true;
        }
        record Details(String buyerName, String message, Long userId, Lang lang) {
        }
        Details d = jdbc.sql("SELECT buyer_name, message, user_id, locale FROM gift_card_purchase WHERE id = :id").param("id", p.id())
                .query((rs, n) -> new Details(rs.getString("buyer_name"), rs.getString("message"),
                        (Long) rs.getObject("user_id"), Lang.of(rs.getString("locale"))))
                .single();
        Lang l = d.lang();
        GiftCardService.Issued card = cards.issue(new NewCard(p.amount(), "PURCHASE", p.recipientName(), p.recipientEmail(),
                d.buyerName(), d.message(), null, null, "Bought online: " + p.number(), l));
        jdbc.sql("""
                        UPDATE gift_card_purchase SET status = 'PAID', payment_status = 'PAID', gift_card_id = :card, paid_at = :now
                        WHERE id = :id
                        """)
                .param("card", card.id()).param("now", Timestamp.from(clock.instant())).param("id", p.id()).update();
        outbox.enqueueEmail(p.buyerEmail(), new EmailContent(
                l.t("Your gift card " + p.number() + " is on its way", "Votre carte-cadeau " + p.number() + " est en route"),
                EmailContent.hi(l, d.buyerName()),
                List.of(l.t("Thanks! We've emailed your " + l.money(p.amount()) + " Block & Sole gift card to "
                                        + p.recipientName() + " (" + mask(p.recipientEmail()) + ").",
                                "Merci! Nous avons envoyé votre carte-cadeau Block & Sole de " + l.money(p.amount()) + " à "
                                        + p.recipientName() + " (" + mask(p.recipientEmail()) + ")."),
                        l.t("Amount paid: " + l.money(p.amount()) + " CAD. Gift cards are not taxed; tax is charged when the card is spent.",
                                "Montant payé : " + l.money(p.amount()) + " CAD. Les cartes-cadeaux ne sont pas taxées; les taxes "
                                        + "s’appliquent quand la carte est utilisée."),
                        l.t("Purchase number: ", "Numéro d’achat : ") + p.number()),
                l.t("Keep shopping", "Continuer à magasiner"), mail.link(l, "/"),
                l.t("Gift cards are final sale and can't be refunded or exchanged for cash.",
                        "Les cartes-cadeaux sont des ventes finales et ne peuvent être ni remboursées ni échangées contre de l’argent."), l));
        log.info("Gift card purchase {} paid; card {} issued", p.number(), card.id());
        return true;
    }

    /** A declined attempt; the buyer may try another card. Returns false when it is not a gift card purchase. */
    @Transactional
    public boolean markFailed(String providerRef) {
        Optional<Long> id = jdbc.sql("SELECT id FROM gift_card_purchase WHERE provider_ref = :ref FOR UPDATE")
                .param("ref", providerRef).query(Long.class).optional();
        id.ifPresent(i -> jdbc.sql("UPDATE gift_card_purchase SET payment_status = 'FAILED' WHERE id = :id AND payment_status = 'PENDING'")
                .param("id", i).update());
        return id.isPresent();
    }

    private static String newNumber() {
        StringBuilder b = new StringBuilder("GC-");
        for (int i = 0; i < 8; i++) {
            b.append(NUMBER_ALPHABET.charAt(RANDOM.nextInt(NUMBER_ALPHABET.length())));
        }
        return b.toString();
    }
}
