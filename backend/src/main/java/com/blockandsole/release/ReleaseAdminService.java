package com.blockandsole.release;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.catalog.CatalogueCache;
import com.blockandsole.catalog.ImageUrls;
import com.blockandsole.release.ReleaseApi.AdminRelease;
import com.blockandsole.release.ReleaseApi.AdminReleasePage;
import com.blockandsole.release.ReleaseApi.ChangeState;
import com.blockandsole.release.ReleaseApi.ColourwayOption;
import com.blockandsole.release.ReleaseApi.CreateRelease;
import com.blockandsole.release.ReleaseApi.UpdateRelease;
import com.blockandsole.release.ReleaseService.Release;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Staff release management (D85): create a release for a colourway, change its time, limit, who may buy and the
 * Elite window, delay, cancel, or delete one nothing was ordered from. Every change is audited and customers
 * waiting on a reminder are emailed when the date changes, or the release is delayed or cancelled.
 */
@Service
public class ReleaseAdminService {

    static final int MAX_PAGE_SIZE = 50;

    private final JdbcClient jdbc;
    private final Clock clock;
    private final ImageUrls images;
    private final ReleaseService releases;
    private final ReleaseAlertService alerts;
    private final AuditService audit;
    private final CatalogueCache catalogue;
    private final DrawService draws;

    ReleaseAdminService(JdbcClient jdbc, Clock clock, ImageUrls images, ReleaseService releases,
                        ReleaseAlertService alerts, AuditService audit, CatalogueCache catalogue, DrawService draws) {
        this.draws = draws;
        this.jdbc = jdbc;
        this.clock = clock;
        this.images = images;
        this.releases = releases;
        this.alerts = alerts;
        this.audit = audit;
        this.catalogue = catalogue;
    }

    private static final String SELECT = """
            SELECT r.id, r.colourway_id, r.release_at, r.state, r.purchase_limit, r.members_only, r.early_minutes, r.note, r.method, r.entry_opens_at, r.drawn_at, r.draw_closed_at,
                   r.version, p.id AS product_id, p.name AS product_name, p.status AS product_status, b.name AS brand_name,
                   c.name AS colourway_name, c.style_code, COALESCE(cw.price, c.regular_price) AS price,
                   COALESCE(cw.available, 0) AS available,
                   (SELECT count(*) FROM stock_alert a WHERE a.colourway_id = r.colourway_id AND a.kind = 'RELEASE'
                      AND a.sent_at IS NULL) AS reminders,
                   (SELECT COALESCE(SUM(rp.quantity), 0) FROM release_purchase rp
                      JOIN customer_order o ON o.id = rp.order_id AND o.status NOT IN ('CANCELLED', 'EXPIRED')
                      WHERE rp.release_id = r.id) AS pairs, %s
            FROM product_release r
            JOIN colourway c ON c.id = r.colourway_id
            JOIN product p ON p.id = c.product_id
            JOIN brand b ON b.id = p.brand_id
            LEFT JOIN colourway_listing cw ON cw.id = c.id
            LEFT JOIN product_image i ON i.id = cw.primary_image_id
            """.formatted(ImageUrls.columns("i", "img"));

    /** {@code view}: upcoming (scheduled, not yet out, or delayed), live (out), cancelled, or all. */
    @Transactional(readOnly = true)
    public AdminReleasePage list(String view, String q, int page, int pageSize) {
        int size = Math.max(1, Math.min(pageSize, MAX_PAGE_SIZE));
        int p = Math.max(1, page);
        String where = switch (view == null ? "upcoming" : view) {
            case "live" -> "r.state = 'SCHEDULED' AND r.release_at <= :now";
            case "cancelled" -> "r.state = 'CANCELLED'";
            case "all" -> "TRUE";
            default -> "((r.state = 'SCHEDULED' AND r.release_at > :now) OR r.state = 'DELAYED')";
        };
        String search = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        if (!search.isEmpty()) {
            where += " AND (lower(p.name) LIKE :q OR lower(c.style_code) LIKE :q OR lower(b.name) LIKE :q)";
        }
        String order = "live".equals(view) || "cancelled".equals(view) ? "r.release_at DESC" : "r.release_at";
        Timestamp now = Timestamp.from(clock.instant());
        String like = "%" + search.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        long total = jdbc.sql("""
                        SELECT count(*) FROM product_release r JOIN colourway c ON c.id = r.colourway_id
                        JOIN product p ON p.id = c.product_id JOIN brand b ON b.id = p.brand_id WHERE\s""" + where)
                .param("now", now).param("q", like).query(Long.class).single();
        int early = releases.earlyMinutesSetting();
        List<AdminRelease> items = jdbc.sql(SELECT + " WHERE " + where + " ORDER BY " + order + ", r.id LIMIT :limit OFFSET :offset")
                .param("now", now).param("q", like).param("limit", size).param("offset", (p - 1L) * size)
                .query((rs, n) -> row(rs, early))
                .list();
        return new AdminReleasePage(items, p, size, total);
    }

    @Transactional(readOnly = true)
    public AdminRelease get(long id) {
        int early = releases.earlyMinutesSetting();
        return jdbc.sql(SELECT + " WHERE r.id = :id").param("id", id).query((rs, n) -> row(rs, early)).optional()
                .orElseThrow(() -> ApiException.notFound("Release"));
    }

    private AdminRelease row(java.sql.ResultSet rs, int early) throws java.sql.SQLException {
        Release r = ReleaseService.release(rs, early);
        Object own = rs.getObject("early_minutes");
        return new AdminRelease(r.id(), rs.getLong("product_id"), rs.getString("product_name"),
                rs.getString("product_status"), rs.getString("brand_name"), rs.getString("colourway_name"),
                rs.getString("style_code"), images.read(rs, "img"), rs.getBigDecimal("price"), r.releaseAt(), r.state(),
                releases.status(r, rs.getInt("available")).name(), r.purchaseLimit(), r.membersOnly(),
                own == null ? null : ((Number) own).intValue(), r.earlyMinutes(), r.note(), rs.getLong("reminders"),
                rs.getLong("pairs"), opened(r), rs.getInt("version"), r.method(), r.entryOpensAt(),
                DrawService.phase(r, clock.instant()), r.drawnAt(), r.drawClosedAt());
    }

    /**
     * Opened for anyone (the Elite window counts; for a draw, once entries open): its times and method can no
     * longer change.
     */
    private boolean opened(Release r) {
        Instant from = r.draw() ? r.entryOpensAt() : r.earlyOpensAt();
        return "SCHEDULED".equals(r.state()) && !clock.instant().isBefore(from);
    }

    /** Checks the sale method and the draw entry window; returns the entry opening time to store (null: first-come). */
    private Instant drawWindow(String method, Instant entryOpensAt, Instant releaseAt) {
        String m = method == null ? "FIRST_COME" : method;
        if (!m.equals("FIRST_COME") && !m.equals("DRAW")) {
            throw field("method", "INVALID", "Choose first come or draw.");
        }
        if (m.equals("FIRST_COME")) {
            return null;
        }
        if (entryOpensAt == null) {
            throw field("entryOpensAt", "REQUIRED", "Choose when entries open.");
        }
        if (!entryOpensAt.isBefore(releaseAt.minus(java.time.Duration.ofMinutes(15)))) {
            throw field("entryOpensAt", "ORDER", "Entries must open at least 15 minutes before the draw.");
        }
        if (entryOpensAt.isBefore(clock.instant().minusSeconds(60))) {
            throw field("entryOpensAt", "PAST", "Choose a time in the future.");
        }
        return entryOpensAt;
    }

    /** Colourways of products that are not archived or discontinued and have no release yet. */
    @Transactional(readOnly = true)
    public List<ColourwayOption> colourways(String q) {
        String search = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        String like = "%" + search.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return jdbc.sql("""
                        SELECT c.id, c.style_code, p.name AS product_name, b.name AS brand_name, c.name AS colourway_name,
                               p.status, %s
                        FROM colourway c
                        JOIN product p ON p.id = c.product_id AND p.status IN ('DRAFT', 'COMING_SOON', 'ACTIVE')
                        JOIN brand b ON b.id = p.brand_id
                        LEFT JOIN product_image i ON i.colourway_id = c.id AND i.is_primary AND i.deleted_at IS NULL
                            AND i.status = 'READY'
                        WHERE c.active AND NOT EXISTS (SELECT 1 FROM product_release r WHERE r.colourway_id = c.id)
                          AND (lower(p.name) LIKE :q OR lower(c.style_code) LIKE :q OR lower(b.name) LIKE :q
                               OR lower(c.name) LIKE :q)
                        ORDER BY p.name, c.position, c.id
                        LIMIT 20
                        """.formatted(ImageUrls.columns("i", "img")))
                .param("q", like)
                .query((rs, n) -> new ColourwayOption(rs.getLong("id"), rs.getString("style_code"),
                        rs.getString("product_name"), rs.getString("brand_name"), rs.getString("colourway_name"),
                        rs.getString("status"), images.read(rs, "img")))
                .list();
    }

    /** A draw's entries, results per size and audit trail. */
    @Transactional(readOnly = true)
    public DrawService.AdminDraw draw(long id) {
        int early = releases.earlyMinutesSetting();
        Release r = jdbc.sql(ReleaseService.SELECT + " WHERE r.id = :id").param("id", id)
                .query((rs, n) -> ReleaseService.release(rs, early)).optional()
                .orElseThrow(() -> ApiException.notFound("Release"));
        if (!r.draw()) {
            throw ApiException.notFound("Draw");
        }
        return draws.admin(r);
    }

    @Transactional
    public AdminRelease create(long actorId, CreateRelease in) {
        Long colourwayId = jdbc.sql("""
                        SELECT c.id FROM colourway c
                        JOIN product p ON p.id = c.product_id AND p.status IN ('DRAFT', 'COMING_SOON', 'ACTIVE')
                        WHERE c.style_code = :s AND c.active
                        """)
                .param("s", in.styleCode().trim()).query(Long.class).optional()
                .orElseThrow(() -> field("styleCode", "NOT_FOUND", "Choose an active colour of a product that is not archived."));
        if (jdbc.sql("SELECT count(*) FROM product_release WHERE colourway_id = :c").param("c", colourwayId)
                .query(Integer.class).single() > 0) {
            throw field("styleCode", "TAKEN", "This colour already has a release.");
        }
        future(in.releaseAt());
        Instant entries = drawWindow(in.method(), in.entryOpensAt(), in.releaseAt());
        long id = jdbc.sql("""
                        INSERT INTO product_release (colourway_id, release_at, purchase_limit, members_only, early_minutes,
                            method, entry_opens_at, created_by)
                        VALUES (:c, :at, :limit, :members, :early, :method, :entries, :by) RETURNING id
                        """)
                .param("method", entries == null ? "FIRST_COME" : "DRAW")
                .param("entries", entries == null ? null : Timestamp.from(entries), java.sql.Types.TIMESTAMP)
                .param("c", colourwayId).param("at", Timestamp.from(in.releaseAt())).param("limit", in.purchaseLimit())
                .param("members", in.membersOnly()).param("early", in.earlyMinutes(), java.sql.Types.SMALLINT)
                .param("by", actorId).query(Long.class).single();
        AdminRelease after = get(id);
        audit.record(actorId, new Change("release.create", "release", id,
                "Release " + after.styleCode() + " on " + after.releaseAt(), null, snapshot(after)));
        ReleaseService.afterCommit(catalogue::evictAll);
        return after;
    }

    @Transactional
    public AdminRelease update(long actorId, long id, UpdateRelease in) {
        AdminRelease before = lock(id, in.version());
        if ("CANCELLED".equals(before.state())) {
            throw new ApiException(ErrorCode.CONFLICT, "A cancelled release can't be changed.");
        }
        boolean moved = !before.releaseAt().equals(in.releaseAt());
        if (moved) {
            if (before.opened()) {
                throw field("releaseAt", "LOCKED", "This release is already on sale: its time can't change.");
            }
            future(in.releaseAt());
        }
        String method = in.method() == null ? before.method() : in.method();
        Instant entryOpensAt = in.entryOpensAt() == null && "DRAW".equals(method) ? before.entryOpensAt() : in.entryOpensAt();
        boolean windowChanged = !method.equals(before.method())
                || !java.util.Objects.equals(before.entryOpensAt(), "DRAW".equals(method) ? entryOpensAt : null);
        if (windowChanged && before.opened()) {
            throw field("method", "LOCKED", "Entries or sales have started: the sale method can't change.");
        }
        Instant entries = windowChanged || moved ? drawWindow(method, entryOpensAt, in.releaseAt())
                : before.entryOpensAt();
        boolean rescheduled = "DELAYED".equals(before.state());
        if (rescheduled && !moved) {
            throw field("releaseAt", "REQUIRED", "Choose the new release time.");
        }
        jdbc.sql("""
                        UPDATE product_release SET release_at = :at, purchase_limit = :limit, members_only = :members,
                            early_minutes = :early, state = 'SCHEDULED', note = CASE WHEN :resched THEN NULL ELSE note END,
                            method = :method, entry_opens_at = :entries, version = version + 1, updated_at = now()
                        WHERE id = :id
                        """)
                .param("method", entries == null ? "FIRST_COME" : "DRAW")
                .param("entries", entries == null ? null : Timestamp.from(entries), java.sql.Types.TIMESTAMP)
                .param("at", Timestamp.from(in.releaseAt())).param("limit", in.purchaseLimit())
                .param("members", in.membersOnly()).param("early", in.earlyMinutes(), java.sql.Types.SMALLINT)
                .param("resched", rescheduled).param("id", id).update();
        AdminRelease after = get(id);
        int told = moved ? alerts.releaseChanged(id, "RESCHEDULED") : 0;
        audit.record(actorId, new Change(rescheduled ? "release.reschedule" : "release.update", "release", id,
                "Release " + after.styleCode() + (moved ? " moved to " + after.releaseAt() + ", " + told + " reminder(s) emailed" : " updated"),
                snapshot(before), snapshot(after)));
        ReleaseService.afterCommit(catalogue::evictAll);
        return after;
    }

    /** Delays a release that is not on sale yet: sales stay closed until it is given a new time. */
    @Transactional
    public AdminRelease delay(long actorId, long id, ChangeState in) {
        AdminRelease before = lock(id, in.version());
        if (!"SCHEDULED".equals(before.state()) || before.opened()) {
            throw new ApiException(ErrorCode.CONFLICT, "Only a release that is not on sale yet can be delayed.");
        }
        return changeState(actorId, before, "DELAYED", in.note());
    }

    /** Cancels a release: it can no longer be bought. Orders already placed are not changed. */
    @Transactional
    public AdminRelease cancel(long actorId, long id, ChangeState in) {
        AdminRelease before = lock(id, in.version());
        if ("CANCELLED".equals(before.state())) {
            throw new ApiException(ErrorCode.CONFLICT, "This release is already cancelled.");
        }
        return changeState(actorId, before, "CANCELLED", in.note());
    }

    private AdminRelease changeState(long actorId, AdminRelease before, String state, String note) {
        String clean = note == null || note.isBlank() ? null : note.trim();
        if (clean != null && (clean.contains("<") || clean.contains(">"))) {
            throw field("note", "INVALID", "Use plain text without < or >.");
        }
        jdbc.sql("""
                        UPDATE product_release SET state = :state, note = :note, version = version + 1, updated_at = now()
                        WHERE id = :id
                        """)
                .param("state", state).param("note", clean).param("id", before.id()).update();
        int told = alerts.releaseChanged(before.id(), state);
        if ("CANCELLED".equals(state)) {
            draws.cancelled(before.id());
        }
        AdminRelease after = get(before.id());
        audit.record(actorId, new Change("CANCELLED".equals(state) ? "release.cancel" : "release.delay", "release",
                before.id(), "Release " + before.styleCode() + " " + state.toLowerCase(Locale.ROOT) + ", " + told
                        + " reminder(s) emailed", snapshot(before), snapshot(after)));
        ReleaseService.afterCommit(catalogue::evictAll);
        return after;
    }

    /** Deletes a release nobody ordered from; its waiting reminders go with it. */
    @Transactional
    public void delete(long actorId, long id, int version) {
        AdminRelease before = lock(id, version);
        if (jdbc.sql("SELECT count(*) FROM release_purchase WHERE release_id = :id").param("id", id)
                .query(Integer.class).single() > 0) {
            throw new ApiException(ErrorCode.IN_USE, "Orders include this release: cancel it instead.");
        }
        if (jdbc.sql("SELECT count(*) FROM draw_entry WHERE release_id = :id").param("id", id)
                .query(Integer.class).single() > 0) {
            throw new ApiException(ErrorCode.IN_USE, "Customers entered this draw: cancel it instead.");
        }
        jdbc.sql("DELETE FROM stock_alert WHERE colourway_id = (SELECT colourway_id FROM product_release WHERE id = :id) AND kind = 'RELEASE'")
                .param("id", id).update();
        jdbc.sql("DELETE FROM product_release WHERE id = :id").param("id", id).update();
        audit.record(actorId, new Change("release.delete", "release", id, "Release " + before.styleCode() + " deleted",
                snapshot(before), null));
        ReleaseService.afterCommit(catalogue::evictAll);
    }

    private AdminRelease lock(long id, int version) {
        Integer current = jdbc.sql("SELECT version FROM product_release WHERE id = :id FOR UPDATE").param("id", id)
                .query(Integer.class).optional().orElseThrow(() -> ApiException.notFound("Release"));
        if (current != version) {
            throw new ApiException(ErrorCode.STALE_VERSION, "Someone changed this release. Reload to see their change.");
        }
        return get(id);
    }

    private void future(Instant at) {
        if (!at.isAfter(clock.instant().plusSeconds(60))) {
            throw field("releaseAt", "PAST", "Choose a time in the future.");
        }
    }

    private static ApiException field(String field, String code, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message, List.of(new FieldErrorDto(field, code, message)));
    }

    private static Map<String, Object> snapshot(AdminRelease r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("styleCode", r.styleCode());
        m.put("releaseAt", r.releaseAt().toString());
        m.put("state", r.state());
        m.put("purchaseLimit", r.purchaseLimit());
        m.put("membersOnly", r.membersOnly());
        m.put("earlyMinutes", r.earlyMinutes());
        m.put("note", r.note());
        m.put("method", r.method());
        m.put("entryOpensAt", r.entryOpensAt() == null ? null : r.entryOpensAt().toString());
        return m;
    }
}
