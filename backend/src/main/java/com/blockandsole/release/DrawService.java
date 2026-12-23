package com.blockandsole.release;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.catalog.CatalogueCache;
import com.blockandsole.inventory.StockService;
import com.blockandsole.notification.EmailContent;
import com.blockandsole.notification.MailSettings;
import com.blockandsole.notification.OutboxService;
import com.blockandsole.notification.InAppNotificationService;
import com.blockandsole.notification.InAppNotificationService.Topic;
import com.blockandsole.release.ReleaseService.Release;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.i18n.Lang;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Release draws (spec section 17, D87–D91). Verified members enter once per release with a size; when entries
 * close the draw orders every entry of each size at random with {@link SecureRandom} (equal odds) exactly once.
 * The first places win while pairs last; the rest form the waitlist in the same order. Winners and waitlist offers
 * hold one pair (stock reservation {@code DRAW-<entry>}) for 24 hours and pay through the normal bag and checkout.
 * When no hold is left the draw closes, everyone still waiting is told, and what remains sells first-come.
 * Staff can run a due draw but never choose winners; every step is written to {@code draw_event}.
 */
@Service
public class DrawService {

    private static final Logger log = LoggerFactory.getLogger(DrawService.class);
    static final Duration HOLD = Duration.ofHours(24);
    /** Reservations outlive the hold a little, so the draw job (not the generic expiry) settles them. */
    static final Duration MARGIN = Duration.ofHours(1);
    static final String PREFIX = "DRAW-";

    private final SecureRandom random = new SecureRandom();
    private final JdbcClient jdbc;
    private final Clock clock;
    private final ReleaseService releases;
    private final StockService stock;
    private final OutboxService outbox;
    private final InAppNotificationService notifications;
    private final MailSettings mail;
    private final AuditService audit;
    private final CatalogueCache catalogue;

    DrawService(JdbcClient jdbc, Clock clock, ReleaseService releases, StockService stock, OutboxService outbox,
                MailSettings mail, AuditService audit, CatalogueCache catalogue, InAppNotificationService notifications) {
        this.notifications = notifications;
        this.jdbc = jdbc;
        this.clock = clock;
        this.releases = releases;
        this.stock = stock;
        this.outbox = outbox;
        this.mail = mail;
        this.audit = audit;
        this.catalogue = catalogue;
    }

    /** Where a draw is: NOT_OPEN, OPEN (entries), DRAWING (entries closed, not run), RESULTS (holds), CLOSED. */
    public static String phase(Release r, Instant now) {
        if (!r.draw()) {
            return null;
        }
        if (r.drawClosedAt() != null) {
            return "CLOSED";
        }
        if (r.drawnAt() != null) {
            return "RESULTS";
        }
        if (now.isBefore(r.entryOpensAt())) {
            return "NOT_OPEN";
        }
        return now.isBefore(r.releaseAt()) ? "OPEN" : "DRAWING";
    }

    /** The customer's own entry, as they see it. {@code waitlistPosition} only while on the waitlist. */
    public record MyEntry(long id, String status, String sku, String size, Instant payBy, Integer waitlistPosition) {
    }

    private record Entry(long id, long releaseId, long userId, long variantId, String status, Integer rank,
                         Instant payBy, Long orderId) {
    }

    private static final String ENTRY = """
            SELECT id, release_id, user_id, variant_id, status, draw_rank, pay_by, order_id FROM draw_entry""";

    private static Entry entry(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp payBy = rs.getTimestamp("pay_by");
        return new Entry(rs.getLong("id"), rs.getLong("release_id"), rs.getLong("user_id"), rs.getLong("variant_id"),
                rs.getString("status"), (Integer) rs.getObject("draw_rank"), payBy == null ? null : payBy.toInstant(),
                (Long) rs.getObject("order_id"));
    }

    // --- entering ---------------------------------------------------------------------------------

    /** Enters the draw for one size, or changes the size of an entry (until entries close). */
    @Transactional
    public MyEntry enter(long userId, String styleCode, String sku) {
        Release r = lockForEntry(styleCode);
        Long variantId = jdbc.sql("""
                        SELECT v.id FROM product_variant v WHERE v.sku = :sku AND v.colourway_id = :c AND v.active
                        """)
                .param("sku", sku).param("c", r.colourwayId()).query(Long.class).optional()
                .orElseThrow(() -> ApiException.notFound("Size"));
        if (!releases.buyer(userId).confirmed()) {
            throw new ApiException(ErrorCode.MEMBERS_ONLY, "Confirm your email address to enter draws.");
        }
        if (releases.bought(r.id(), userId, releases.accountEmailHash(userId), null) >= r.purchaseLimit()) {
            throw new ApiException(ErrorCode.PURCHASE_LIMIT, "You already have the most pairs this release allows.");
        }
        Entry before = jdbc.sql(ENTRY + " WHERE release_id = :r AND user_id = :u FOR UPDATE")
                .param("r", r.id()).param("u", userId).query((rs, n) -> entry(rs)).optional().orElse(null);
        long id;
        String event;
        if (before == null) {
            id = jdbc.sql("""
                            INSERT INTO draw_entry (release_id, user_id, variant_id) VALUES (:r, :u, :v) RETURNING id
                            """)
                    .param("r", r.id()).param("u", userId).param("v", variantId).query(Long.class).single();
            event = "ENTERED";
        } else {
            id = before.id();
            boolean same = "ENTERED".equals(before.status()) && before.variantId() == variantId;
            if (same) {
                return mine(r.id(), userId);
            }
            event = "ENTERED".equals(before.status()) ? "CHANGED" : "ENTERED";
            jdbc.sql("""
                            UPDATE draw_entry SET variant_id = :v, status = 'ENTERED', version = version + 1, updated_at = now()
                            WHERE id = :id
                            """)
                    .param("v", variantId).param("id", id).update();
        }
        String size = sizeLabel(variantId);
        event(r.id(), id, event, "Size " + size, null);
        Info info = info(id);
        Lang l = info.lang();
        boolean changed = "CHANGED".equals(event);
        tell(info, new EmailContent(
                (changed ? l.t("Size changed: ", "Pointure changée : ") : l.t("You're in the draw: ", "Vous participez au tirage : "))
                        + info.title(),
                EmailContent.hi(l, info.firstName()),
                List.of(changed
                                ? l.t("Your entry for the " + info.title() + " draw is now for size " + size + ".",
                                        "Votre inscription au tirage de " + info.title() + " est maintenant en pointure " + size + ".")
                                : l.t("You're entered in the draw for the " + info.title() + " in size " + size + ".",
                                        "Vous êtes inscrit au tirage de " + info.title() + " en pointure " + size + "."),
                        l.t("Entries close and the draw runs " + releases.when(l, r.releaseAt())
                                        + ". Every entry for a size has the same chance. We'll email you the result.",
                                "Les inscriptions ferment et le tirage a lieu " + releases.when(l, r.releaseAt())
                                        + ". Chaque inscription pour une pointure a la même chance. Nous vous écrirons le résultat."),
                        l.t("You can change your size or withdraw until then.",
                                "Vous pouvez changer de pointure ou vous retirer d’ici là.")),
                viewRelease(l), mail.link(l, info.path()), rules(l), l));
        return mine(r.id(), userId);
    }

    /** Withdraws an entry before entries close. */
    @Transactional
    public void withdraw(long userId, String styleCode) {
        Release r = lockForEntry(styleCode);
        Long id = jdbc.sql("""
                        UPDATE draw_entry SET status = 'WITHDRAWN', version = version + 1, updated_at = now()
                        WHERE release_id = :r AND user_id = :u AND status = 'ENTERED' RETURNING id
                        """)
                .param("r", r.id()).param("u", userId).query(Long.class).optional()
                .orElseThrow(() -> ApiException.notFound("Entry"));
        event(r.id(), id, "WITHDRAWN", null, null);
    }

    /** A draw release that takes entries now, locked against the draw run. */
    private Release lockForEntry(String styleCode) {
        int early = releases.earlyMinutesSetting();
        Release r = jdbc.sql(ReleaseService.SELECT + """
                         JOIN colourway c ON c.id = r.colourway_id
                         JOIN product p ON p.id = c.product_id AND p.status IN ('COMING_SOON', 'ACTIVE')
                        WHERE c.style_code = :s AND c.active FOR SHARE OF r""")
                .param("s", styleCode).query((rs, n) -> ReleaseService.release(rs, early)).optional()
                .orElseThrow(() -> ApiException.notFound("Release"));
        if (!r.draw()) {
            throw new ApiException(ErrorCode.CONFLICT, "This release isn't a draw.");
        }
        String phase = phase(r, clock.instant());
        if (!"SCHEDULED".equals(r.state()) || !"OPEN".equals(phase)) {
            throw new ApiException(ErrorCode.RELEASE_CLOSED, "NOT_OPEN".equals(phase) && "SCHEDULED".equals(r.state())
                    ? Lang.ofRequest().t("Entries open " + releases.when(r.entryOpensAt()) + ".",
                            "Les inscriptions ouvrent " + releases.when(Lang.FR, r.entryOpensAt()) + ".")
                    : "Entries for this draw are closed.");
        }
        return r;
    }

    /** The customer's entry in a release, or null (withdrawn entries count as none). */
    @Transactional(readOnly = true)
    public MyEntry mine(long releaseId, long userId) {
        return jdbc.sql("""
                        SELECT de.id, de.status, v.sku, v.size_label, de.pay_by,
                               CASE WHEN de.status = 'WAITLIST' THEN
                                 (SELECT COUNT(*) + 1 FROM draw_entry w WHERE w.release_id = de.release_id
                                    AND w.variant_id = de.variant_id AND w.status = 'WAITLIST' AND w.draw_rank < de.draw_rank)
                               END AS position
                        FROM draw_entry de JOIN product_variant v ON v.id = de.variant_id
                        WHERE de.release_id = :r AND de.user_id = :u AND de.status <> 'WITHDRAWN'
                        """)
                .param("r", releaseId).param("u", userId)
                .query((rs, n) -> new MyEntry(rs.getLong("id"), rs.getString("status"), rs.getString("sku"),
                        rs.getString("size_label"), ReleaseService.instant(rs, "pay_by"),
                        rs.getObject("position") == null ? null : ((Number) rs.getObject("position")).intValue()))
                .optional().orElse(null);
    }

    // --- the draw -----------------------------------------------------------------------------------

    /** What a draw run did. {@code ran} false: it had already run, and nothing changed. */
    public record RunResult(boolean ran, int entries, int winners, int waitlisted) {
    }

    /** Draw releases whose entries closed and that have not run yet. */
    @Transactional(readOnly = true)
    public List<Long> due() {
        return jdbc.sql("""
                        SELECT id FROM product_release
                        WHERE method = 'DRAW' AND state = 'SCHEDULED' AND drawn_at IS NULL AND release_at <= :now
                        ORDER BY release_at LIMIT 20
                        """)
                .param("now", Timestamp.from(clock.instant())).query(Long.class).list();
    }

    /**
     * Runs a draw once. Locks the release, so two runs at the same moment wait for each other; the second sees
     * {@code drawn_at} and changes nothing. {@code actorId} is the staff member who ran it, or null for the job.
     */
    @Transactional
    public RunResult run(long releaseId, Long actorId) {
        int early = releases.earlyMinutesSetting();
        Release r = jdbc.sql(ReleaseService.SELECT + " WHERE r.id = :id FOR UPDATE")
                .param("id", releaseId).query((rs, n) -> ReleaseService.release(rs, early)).optional()
                .orElseThrow(() -> ApiException.notFound("Release"));
        if (!r.draw()) {
            throw new ApiException(ErrorCode.CONFLICT, "This release isn't a draw.");
        }
        if (r.drawnAt() != null) {
            return counts(releaseId, false);
        }
        if (!"SCHEDULED".equals(r.state())) {
            throw new ApiException(ErrorCode.CONFLICT, "A delayed or cancelled release can't be drawn.");
        }
        if (clock.instant().isBefore(r.releaseAt())) {
            throw new ApiException(ErrorCode.CONFLICT, "The draw can run once entries close, " + releases.when(r.releaseAt()) + ".");
        }
        releases.openDue(); // the product goes on sale at the release time, so winners can check out
        List<Entry> entries = jdbc.sql(ENTRY + " WHERE release_id = :r AND status = 'ENTERED' ORDER BY id")
                .param("r", releaseId).query((rs, n) -> entry(rs)).list();
        Map<Long, List<Entry>> bySize = new TreeMap<>();
        entries.forEach(e -> bySize.computeIfAbsent(e.variantId(), k -> new ArrayList<>()).add(e));
        int winners = 0;
        int waitlisted = 0;
        for (Map.Entry<Long, List<Entry>> size : bySize.entrySet()) {
            List<Entry> order = new ArrayList<>(size.getValue());
            Collections.shuffle(order, random); // uniform: every order of the entries is equally likely
            int pairs = stock.availableOnline(size.getKey());
            for (int i = 0; i < order.size(); i++) {
                Entry e = order.get(i);
                jdbc.sql("UPDATE draw_entry SET draw_rank = :rank, status = 'WAITLIST', updated_at = now() WHERE id = :id")
                        .param("rank", i + 1).param("id", e.id()).update();
                if (i < pairs) {
                    hold(r, e.id(), "WON");
                    winners++;
                } else {
                    event(releaseId, e.id(), "WAITLISTED", "Place " + (i - pairs + 1) + " for size " + sizeLabel(e.variantId()), null);
                    waitlistedEmail(r, e.id(), i - pairs + 1);
                    waitlisted++;
                }
            }
        }
        jdbc.sql("UPDATE product_release SET drawn_at = :now, drawn_by = :by, updated_at = now() WHERE id = :id")
                .param("now", Timestamp.from(clock.instant())).param("by", actorId, java.sql.Types.BIGINT)
                .param("id", releaseId).update();
        String summary = entries.size() + (entries.size() == 1 ? " entry, " : " entries, ") + winners
                + (winners == 1 ? " winner, " : " winners, ") + waitlisted + " on the waitlist";
        event(releaseId, null, "DRAWN", summary, actorId);
        if (actorId != null) {
            audit.record(actorId, new Change("release.draw", "release", releaseId, "Draw run: " + summary, null, null));
        }
        log.info("Draw for release {} ran: {}", releaseId, summary);
        settleLocked(releaseId); // closes at once when nobody won a pair
        ReleaseService.afterCommit(catalogue::evictAll);
        return new RunResult(true, entries.size(), winners, waitlisted);
    }

    private RunResult counts(long releaseId, boolean ran) {
        Map<String, Integer> byStatus = new HashMap<>();
        jdbc.sql("SELECT status, COUNT(*) FROM draw_entry WHERE release_id = :r AND draw_rank IS NOT NULL GROUP BY status")
                .param("r", releaseId)
                .query((rs, n) -> Map.entry(rs.getString(1), rs.getInt(2))).list()
                .forEach(e -> byStatus.put(e.getKey(), e.getValue()));
        int total = byStatus.values().stream().mapToInt(Integer::intValue).sum();
        int won = byStatus.getOrDefault("WON", 0) + byStatus.getOrDefault("PURCHASED", 0) + byStatus.getOrDefault("EXPIRED", 0)
                + byStatus.getOrDefault("OFFERED", 0);
        return new RunResult(ran, total, won, total - won);
    }

    /** Holds one pair for an entry for 24 hours, puts it in the customer's bag and tells them. */
    private void hold(Release r, long entryId, String status) {
        Entry e = jdbc.sql(ENTRY + " WHERE id = :id").param("id", entryId).query((rs, n) -> entry(rs)).single();
        Instant payBy = clock.instant().plus(HOLD);
        stock.reserve(e.variantId(), 1, PREFIX + entryId, HOLD.plus(MARGIN));
        jdbc.sql("UPDATE draw_entry SET status = :s, pay_by = :p, version = version + 1, updated_at = now() WHERE id = :id")
                .param("s", status).param("p", Timestamp.from(payBy)).param("id", entryId).update();
        addToBag(e.userId(), e.variantId());
        String size = sizeLabel(e.variantId());
        event(r.id(), entryId, status, "Size " + size + ", pay by " + releases.when(payBy), null);
        Info info = info(entryId);
        boolean won = "WON".equals(status);
        Lang l = info.lang();
        tell(info, new EmailContent(
                (won ? l.t("You won the draw: ", "Vous avez gagné le tirage : ")
                        : l.t("A pair is yours from the waitlist: ", "Une paire est à vous grâce à la liste d’attente : ")) + info.title(),
                EmailContent.hi(l, info.firstName()),
                List.of(won
                                ? l.t("Good news: your entry for the " + info.title() + " in size " + size + " was drawn.",
                                        "Bonne nouvelle : votre inscription pour " + info.title() + " en pointure " + size + " a été tirée.")
                                : l.t("A pair of the " + info.title() + " in size " + size + " came free, and you're next on the waitlist.",
                                        "Une paire de " + info.title() + " en pointure " + size
                                        + " s’est libérée, et vous êtes la prochaine personne sur la liste d’attente."),
                        l.t("We're holding one pair for you until " + releases.when(l, payBy) + ". It's in your bag: check out before then.",
                                "Nous vous réservons une paire jusqu’au " + releases.when(l, payBy).replaceFirst("^le ", "")
                                        + ". Elle est dans votre sac : payez avant cette heure."),
                        l.t("If you don't pay in time, the pair goes to the next person on the waitlist.",
                                "Si vous ne payez pas à temps, la paire passe à la personne suivante sur la liste d’attente.")),
                l.t("Go to your bag", "Aller à votre sac"), mail.link(l, "/bag"), rules(l), l));
    }

    private void waitlistedEmail(Release r, long entryId, int place) {
        Info info = info(entryId);
        Lang l = info.lang();
        tell(info, new EmailContent(l.t("Draw result: ", "Résultat du tirage : ") + info.title(),
                EmailContent.hi(l, info.firstName()),
                List.of(l.t("Your entry for the " + info.title() + " wasn't drawn for a pair this time.",
                                "Votre inscription pour " + info.title() + " n’a pas été tirée cette fois."),
                        l.t("You're number " + place + " on the waitlist for your size. If a winner doesn't pay within 24 hours, "
                                        + "their pair is offered to the next person on the waitlist, and we'll email you if it's you.",
                                "Vous êtes au rang " + place + " de la liste d’attente pour votre pointure. Si un gagnant ne paie pas "
                                        + "dans les 24 heures, sa paire est offerte à la personne suivante, et nous vous écrirons si c’est vous.")),
                viewRelease(l), mail.link(l, info.path()), rules(l), l));
    }

    /** Puts the held pair in the winner's bag (one pair, not saved for later). */
    private void addToBag(long userId, long variantId) {
        jdbc.sql("INSERT INTO cart (user_id) VALUES (:u) ON CONFLICT (user_id) DO NOTHING").param("u", userId).update();
        jdbc.sql("""
                        INSERT INTO cart_item (cart_id, variant_id, quantity, price_seen)
                        SELECT ct.id, v.id, 1, COALESCE(cl.price, c.sale_price, c.regular_price)
                        FROM cart ct, product_variant v
                        JOIN colourway c ON c.id = v.colourway_id
                        LEFT JOIN colourway_listing cl ON cl.id = c.id
                        WHERE ct.user_id = :u AND v.id = :v
                        ON CONFLICT (cart_id, variant_id) DO UPDATE SET quantity = 1, saved_for_later = FALSE, updated_at = now()
                        """)
                .param("u", userId).param("v", variantId).update();
        jdbc.sql("UPDATE cart SET updated_at = now() WHERE user_id = :u").param("u", userId).update();
    }

    // --- holds, waitlist and closing -------------------------------------------------------------

    /** Draws that ran and are not closed: the job settles each. */
    @Transactional(readOnly = true)
    public List<Long> open() {
        return jdbc.sql("""
                        SELECT id FROM product_release WHERE method = 'DRAW' AND drawn_at IS NOT NULL AND draw_closed_at IS NULL
                        ORDER BY id LIMIT 50
                        """)
                .query(Long.class).list();
    }

    /**
     * Ends holds that passed their time unpaid (an order still waiting for payment keeps its hold until it is
     * paid or expires), offers free pairs to the waitlist in draw order, and closes the draw when no hold is left.
     */
    @Transactional
    public void settle(long releaseId) {
        jdbc.sql("SELECT id FROM product_release WHERE id = :id FOR UPDATE").param("id", releaseId).query(Long.class).single();
        settleLocked(releaseId);
    }

    private void settleLocked(long releaseId) {
        int early = releases.earlyMinutesSetting();
        Release r = jdbc.sql(ReleaseService.SELECT + " WHERE r.id = :id").param("id", releaseId)
                .query((rs, n) -> ReleaseService.release(rs, early)).single();
        if (r.drawnAt() == null || r.drawClosedAt() != null) {
            return;
        }
        Instant now = clock.instant();
        List<Entry> lapsed = jdbc.sql(ENTRY + """
                         de WHERE de.release_id = :r AND de.status IN ('WON', 'OFFERED') AND de.pay_by <= :now
                          AND NOT EXISTS (SELECT 1 FROM customer_order o WHERE o.id = de.order_id AND o.status = 'AWAITING_PAYMENT')
                        ORDER BY de.id""")
                .param("r", releaseId).param("now", Timestamp.from(now)).query((rs, n) -> entry(rs)).list();
        for (Entry e : lapsed) {
            stock.release(PREFIX + e.id());
            jdbc.sql("""
                            UPDATE draw_entry SET status = 'EXPIRED', pay_by = NULL, order_id = NULL, version = version + 1,
                                updated_at = now() WHERE id = :id
                            """)
                    .param("id", e.id()).update();
            event(releaseId, e.id(), "EXPIRED", "Not paid in time", null);
            Info info = info(e.id());
            Lang l = info.lang();
            tell(info, new EmailContent(l.t("Your held pair was released: ", "Votre paire réservée a été libérée : ") + info.title(),
                    EmailContent.hi(l, info.firstName()),
                    List.of(l.t("We held a pair of the " + info.title() + " for you for 24 hours, and the time has passed.",
                                    "Nous vous avons réservé une paire de " + info.title() + " pendant 24 heures, et le délai est écoulé."),
                            l.t("The pair has gone to the next person on the waitlist.",
                                    "La paire est passée à la personne suivante sur la liste d’attente.")),
                    viewRelease(l), mail.link(l, info.path()), rules(l), l));
        }
        if (!"SCHEDULED".equals(r.state())) {
            return; // cancelled after the draw: nothing more is offered
        }
        // Offer pairs that are free (unpaid holds, cancelled orders, restocks) to the waitlist, in draw order.
        List<Long> sizes = jdbc.sql("""
                        SELECT DISTINCT variant_id FROM draw_entry WHERE release_id = :r AND status = 'WAITLIST' ORDER BY variant_id
                        """)
                .param("r", releaseId).query(Long.class).list();
        for (long variantId : sizes) {
            int pairs = stock.availableOnline(variantId);
            List<Long> next = pairs <= 0 ? List.of() : jdbc.sql("""
                            SELECT id FROM draw_entry WHERE release_id = :r AND variant_id = :v AND status = 'WAITLIST'
                            ORDER BY draw_rank LIMIT :n
                            """)
                    .param("r", releaseId).param("v", variantId).param("n", pairs).query(Long.class).list();
            next.forEach(id -> hold(r, id, "OFFERED"));
        }
        int holding = jdbc.sql("SELECT COUNT(*) FROM draw_entry WHERE release_id = :r AND status IN ('WON', 'OFFERED')")
                .param("r", releaseId).query(Integer.class).single();
        if (holding > 0) {
            return;
        }
        List<Long> left = jdbc.sql("""
                        UPDATE draw_entry SET status = 'NOT_SELECTED', version = version + 1, updated_at = now()
                        WHERE release_id = :r AND status = 'WAITLIST' RETURNING id
                        """)
                .param("r", releaseId).query(Long.class).list();
        for (long id : left) {
            event(releaseId, id, "NOT_SELECTED", null, null);
            Info info = info(id);
            Lang l = info.lang();
            tell(info, new EmailContent(l.t("The draw has closed: ", "Le tirage est terminé : ") + info.title(),
                    EmailContent.hi(l, info.firstName()),
                    List.of(l.t("The draw for the " + info.title() + " has closed, and no pair came free for your entry. "
                                    + "Thanks for taking part.",
                                    "Le tirage de " + info.title() + " est terminé, et aucune paire ne s’est libérée pour votre "
                                    + "inscription. Merci d’avoir participé."),
                            l.t("Any pairs left now go on sale first come, first served.",
                                    "Les paires restantes sont maintenant en vente selon le principe du premier arrivé, premier servi.")),
                    viewRelease(l), mail.link(l, info.path()), null, l));
        }
        jdbc.sql("UPDATE product_release SET draw_closed_at = :now, updated_at = now() WHERE id = :id")
                .param("now", Timestamp.from(now)).param("id", releaseId).update();
        event(releaseId, null, "CLOSED", left.size() + " entr" + (left.size() == 1 ? "y" : "ies") + " not selected", null);
        log.info("Draw for release {} closed", releaseId);
        ReleaseService.afterCommit(catalogue::evictAll);
    }

    /**
     * The release was cancelled: holds are let go, every open entry is closed as not selected and told. Orders
     * already placed stay as they are.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void cancelled(long releaseId) {
        List<Entry> open = jdbc.sql(ENTRY + " WHERE release_id = :r AND status IN ('ENTERED', 'WAITLIST', 'WON', 'OFFERED') FOR UPDATE")
                .param("r", releaseId).query((rs, n) -> entry(rs)).list();
        for (Entry e : open) {
            if (e.orderId() != null) {
                continue; // paying now: the order decides, see orderReleased
            }
            closeCancelled(e);
        }
        jdbc.sql("UPDATE product_release SET draw_closed_at = COALESCE(draw_closed_at, :now) WHERE id = :id AND method = 'DRAW' AND drawn_at IS NOT NULL")
                .param("now", Timestamp.from(clock.instant())).param("id", releaseId).update();
        if (!open.isEmpty()) {
            event(releaseId, null, "CLOSED", "Release cancelled", null);
        }
    }

    /** Closes one open entry of a cancelled release: its pair is let go and the customer told. */
    private void closeCancelled(Entry e) {
        close(e, "Release cancelled");
        Info info = info(e.id());
        Lang l = info.lang();
        boolean held = "WON".equals(e.status()) || "OFFERED".equals(e.status());
        tell(info, new EmailContent(l.t("Draw cancelled: ", "Tirage annulé : ") + info.title(),
                EmailContent.hi(l, info.firstName()),
                List.of(l.t("The release of the " + info.title() + " was cancelled, so its draw won't go ahead."
                                + (held ? " The pair we held for you has been released." : ""),
                        "Le lancement de " + info.title() + " a été annulé; le tirage n’aura donc pas lieu."
                                + (held ? " La paire réservée pour vous a été libérée." : ""))),
                viewRelease(l), mail.link(l, info.path()), null, l));
    }

    private void close(Entry e, String why) {
        stock.release(PREFIX + e.id());
        jdbc.sql("""
                        UPDATE draw_entry SET status = 'NOT_SELECTED', pay_by = NULL, order_id = NULL,
                            draw_rank = COALESCE(draw_rank, 0), version = version + 1, updated_at = now() WHERE id = :id
                        """)
                .param("id", e.id()).update();
        event(e.releaseId(), e.id(), "NOT_SELECTED", why, null);
    }

    /**
     * The account is being deleted: entries not drawn yet go, waitlist places are given up and a held pair is freed
     * for the next in line (the draw job offers it). Nobody is told: there is no address left to tell.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int forget(long userId) {
        List<Entry> open = jdbc.sql(ENTRY + " WHERE user_id = :u AND status IN ('WAITLIST', 'WON', 'OFFERED') FOR UPDATE")
                .param("u", userId).query((rs, n) -> entry(rs)).list();
        open.forEach(e -> close(e, "Account deleted"));
        return open.size() + jdbc.sql("DELETE FROM draw_entry WHERE user_id = :u AND status IN ('ENTERED', 'WITHDRAWN')")
                .param("u", userId).update();
    }

    // --- orders ---------------------------------------------------------------------------------------

    /**
     * Moves the customer's held draw pairs into the order being placed, so checkout does not hold them twice.
     * Only sizes on the order move: a pair they are not buying now stays held for them (D142).
     * Returns the units moved per size; the order reserves only the rest.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<Long, Integer> takeHolds(long orderId, String orderNumber, Long userId, Set<Long> orderedVariants,
                                        Instant expiresAt) {
        if (userId == null || orderedVariants.isEmpty()) {
            return Map.of();
        }
        Map<Long, Integer> moved = new HashMap<>();
        List<Entry> held = jdbc.sql(ENTRY + " WHERE user_id = :u AND variant_id IN (:variants) AND status IN ('WON', 'OFFERED') ORDER BY variant_id, id FOR UPDATE")
                .param("u", userId).param("variants", orderedVariants).query((rs, n) -> entry(rs)).list();
        for (Entry e : held) {
            int units = stock.transfer(PREFIX + e.id(), orderNumber, expiresAt);
            if (units > 0) {
                jdbc.sql("UPDATE draw_entry SET order_id = :o, updated_at = now() WHERE id = :id")
                        .param("o", orderId).param("id", e.id()).update();
                moved.merge(e.variantId(), units, Integer::sum);
            }
        }
        return moved;
    }

    /** The order paying for held pairs was paid: those entries are purchased. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void orderPaid(long orderId) {
        List<Entry> paid = jdbc.sql(ENTRY + " WHERE order_id = :o AND status IN ('WON', 'OFFERED') FOR UPDATE")
                .param("o", orderId).query((rs, n) -> entry(rs)).list();
        for (Entry e : paid) {
            stock.release(PREFIX + e.id()); // nothing left normally; a re-held pair from a late payment goes back
            jdbc.sql("UPDATE draw_entry SET status = 'PURCHASED', pay_by = NULL, version = version + 1, updated_at = now() WHERE id = :id")
                    .param("id", e.id()).update();
            event(e.releaseId(), e.id(), "PURCHASED", null, null);
        }
    }

    /**
     * The order holding draw pairs was cancelled or expired unpaid (its stock already went back): the pair is
     * held again for the entry while its 24 hours last; past them, the draw job passes it to the waitlist.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void orderReleased(long orderId) {
        List<Entry> back = jdbc.sql(ENTRY + " WHERE order_id = :o AND status IN ('WON', 'OFFERED') ORDER BY variant_id, id FOR UPDATE")
                .param("o", orderId).query((rs, n) -> entry(rs)).list();
        Instant now = clock.instant();
        for (Entry e : back) {
            if (jdbc.sql("SELECT state = 'CANCELLED' FROM product_release WHERE id = :id").param("id", e.releaseId())
                    .query(Boolean.class).single()) {
                closeCancelled(e); // cancelled while this customer was paying
                continue;
            }
            jdbc.sql("UPDATE draw_entry SET order_id = NULL, updated_at = now() WHERE id = :id").param("id", e.id()).update();
            if (e.payBy().isAfter(now) && stock.availableOnline(e.variantId()) > 0) {
                stock.reserve(e.variantId(), 1, PREFIX + e.id(), Duration.between(now, e.payBy()).plus(MARGIN));
            }
        }
    }

    // --- staff view ------------------------------------------------------------------------------------

    public record SizeResult(String sku, String size, int entries, int won, int offered, int purchased, int expired,
                             int waitlist, int notSelected, int available) {
    }

    public record Event(long id, String event, Long entryId, String entrant, String detail, String actor, Instant at) {
    }

    public record AdminDraw(String phase, Instant entryOpensAt, Instant closesAt, Instant drawnAt, String drawnBy,
                            Instant closedAt, int entries, List<SizeResult> sizes, List<Event> events) {
    }

    /** Entries and results per size and the audit trail (newest first). Names are shortened to first name and initial. */
    @Transactional(readOnly = true)
    public AdminDraw admin(Release r) {
        List<SizeResult> sizes = jdbc.sql("""
                        SELECT v.sku, v.size_label, v.size_sort,
                               COUNT(de.id) FILTER (WHERE de.status <> 'WITHDRAWN') AS entries,
                               COUNT(de.id) FILTER (WHERE de.status = 'WON') AS won,
                               COUNT(de.id) FILTER (WHERE de.status = 'OFFERED') AS offered,
                               COUNT(de.id) FILTER (WHERE de.status = 'PURCHASED') AS purchased,
                               COUNT(de.id) FILTER (WHERE de.status = 'EXPIRED') AS expired,
                               COUNT(de.id) FILTER (WHERE de.status = 'WAITLIST') AS waitlist,
                               COUNT(de.id) FILTER (WHERE de.status = 'NOT_SELECTED') AS not_selected,
                               GREATEST(COALESCE(MAX(va.available), 0), 0) AS available
                        FROM product_variant v
                        LEFT JOIN draw_entry de ON de.variant_id = v.id AND de.release_id = :r
                        LEFT JOIN variant_online_availability va ON va.variant_id = v.id
                        WHERE v.colourway_id = :c AND v.active
                        GROUP BY v.id, v.sku, v.size_label, v.size_sort ORDER BY v.size_sort
                        """)
                .param("r", r.id()).param("c", r.colourwayId())
                .query((rs, n) -> new SizeResult(rs.getString("sku"), rs.getString("size_label"), rs.getInt("entries"),
                        rs.getInt("won"), rs.getInt("offered"), rs.getInt("purchased"), rs.getInt("expired"),
                        rs.getInt("waitlist"), rs.getInt("not_selected"), rs.getInt("available")))
                .list();
        List<Event> events = jdbc.sql("""
                        SELECT e.id, e.event, e.entry_id, e.detail, e.created_at,
                               CASE WHEN u.id IS NULL THEN NULL ELSE u.first_name || ' ' || left(u.last_name, 1) || '.' END AS entrant,
                               CASE WHEN a.id IS NULL THEN NULL ELSE trim(a.first_name || ' ' || a.last_name) END AS actor
                        FROM draw_event e
                        LEFT JOIN draw_entry de ON de.id = e.entry_id
                        LEFT JOIN app_user u ON u.id = de.user_id
                        LEFT JOIN app_user a ON a.id = e.actor_id
                        WHERE e.release_id = :r ORDER BY e.id DESC LIMIT 300
                        """)
                .param("r", r.id())
                .query((rs, n) -> new Event(rs.getLong("id"), rs.getString("event"), (Long) rs.getObject("entry_id"),
                        rs.getString("entrant"), rs.getString("detail"), rs.getString("actor"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
        String drawnBy = jdbc.sql("""
                        SELECT trim(u.first_name || ' ' || u.last_name) FROM product_release r JOIN app_user u ON u.id = r.drawn_by
                        WHERE r.id = :r
                        """)
                .param("r", r.id()).query(String.class).optional().orElse(null);
        int entries = sizes.stream().mapToInt(SizeResult::entries).sum();
        return new AdminDraw(phase(r, clock.instant()), r.entryOpensAt(), r.releaseAt(), r.drawnAt(), drawnBy,
                r.drawClosedAt(), entries, sizes, events);
    }

    // --- helpers ---------------------------------------------------------------------------------------

    private void event(long releaseId, Long entryId, String event, String detail, Long actorId) {
        jdbc.sql("""
                        INSERT INTO draw_event (release_id, entry_id, event, detail, actor_id, created_at)
                        VALUES (:r, :e, :ev, :d, :a, :now)
                        """)
                .param("r", releaseId).param("e", entryId, java.sql.Types.BIGINT).param("ev", event)
                .param("d", detail, java.sql.Types.VARCHAR).param("a", actorId, java.sql.Types.BIGINT)
                .param("now", Timestamp.from(clock.instant())).update();
    }

    private String sizeLabel(long variantId) {
        return jdbc.sql("SELECT size_label FROM product_variant WHERE id = :v").param("v", variantId).query(String.class).single();
    }

    private record Info(long userId, String email, String firstName, String title, String path, Lang lang) {
    }

    private static String viewRelease(Lang l) {
        return l.t("View the release", "Voir le lancement");
    }

    private String rules(Lang l) {
        return l.t("Draw rules: ", "Règlement du tirage : ") + mail.link(l, "/help/draws");
    }

    /** Every draw email also appears in the entrant's notifications, unless they turned those off (D99). */
    private void tell(Info info, EmailContent email) {
        outbox.enqueueEmail(info.email(), email);
        notifications.notify(info.userId(), Topic.DRAW, email.subject(),
                email.paragraphs().isEmpty() ? info.title() : email.paragraphs().get(0), info.path());
    }

    private Info info(long entryId) {
        return jdbc.sql("""
                        SELECT u.id AS user_id, u.email, u.first_name, u.locale, b.name AS brand_name, p.name, c.name AS colourway_name, p.slug, c.style_code
                        FROM draw_entry de
                        JOIN app_user u ON u.id = de.user_id
                        JOIN product_release r ON r.id = de.release_id
                        JOIN colourway c ON c.id = r.colourway_id
                        JOIN product p ON p.id = c.product_id
                        JOIN brand b ON b.id = p.brand_id
                        WHERE de.id = :id
                        """)
                .param("id", entryId)
                .query((rs, n) -> new Info(rs.getLong("user_id"), rs.getString("email"), rs.getString("first_name"),
                        rs.getString("brand_name") + " " + rs.getString("name") + " (" + rs.getString("colourway_name") + ")",
                        "/products/" + rs.getString("slug") + "?colour=" + rs.getString("style_code"),
                        Lang.of(rs.getString("locale"))))
                .single();
    }
}
