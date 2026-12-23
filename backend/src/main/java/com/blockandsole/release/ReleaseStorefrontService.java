package com.blockandsole.release;

import com.blockandsole.catalog.ImageUrls;
import com.blockandsole.release.ReleaseApi.CalendarItem;
import com.blockandsole.release.ReleaseApi.CalendarPage;
import com.blockandsole.release.ReleaseApi.ColourwayRelease;
import com.blockandsole.release.ReleaseApi.ProductReleaseView;
import com.blockandsole.release.ReleaseService.Access;
import com.blockandsole.release.ReleaseService.Buyer;
import com.blockandsole.release.ReleaseService.Release;
import com.blockandsole.release.ReleaseService.Status;
import com.blockandsole.shared.error.ApiException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The release calendar and each product page's release panel (D81). Never cached: status follows the clock. */
@Service
public class ReleaseStorefrontService {

    static final int MAX_PAGE_SIZE = 240;
    /** How long a release stays on the "Released" tab of the calendar. */
    static final Duration PAST_WINDOW = Duration.ofDays(90);

    private final JdbcClient jdbc;
    private final Clock clock;
    private final ImageUrls images;
    private final ReleaseService releases;

    private final DrawService draws;

    ReleaseStorefrontService(JdbcClient jdbc, Clock clock, ImageUrls images, ReleaseService releases, DrawService draws) {
        this.draws = draws;
        this.jdbc = jdbc;
        this.clock = clock;
        this.images = images;
        this.releases = releases;
    }

    /** Visible releases: the product is live or coming soon and the colourway is listed (has its photo). */
    private static final String FROM = """
            FROM product_release r
            JOIN colourway_listing cw ON cw.id = r.colourway_id
            JOIN product p ON p.id = cw.product_id AND p.status IN ('ACTIVE', 'COMING_SOON')
            JOIN brand b ON b.id = p.brand_id AND b.active
            JOIN product_image i ON i.id = cw.primary_image_id
            """;

    /**
     * {@code view} "upcoming": scheduled releases not yet out, and delayed ones, soonest first. "past": releases
     * out in the last 90 days and cancelled ones, latest first.
     */
    @Transactional(readOnly = true)
    public CalendarPage calendar(String view, int page, int pageSize) {
        int size = Math.max(1, Math.min(pageSize, MAX_PAGE_SIZE));
        int p = Math.max(1, page);
        boolean past = "past".equals(view);
        String where = past
                ? "WHERE (r.state = 'SCHEDULED' AND r.release_at <= :now AND r.release_at > :since) "
                  + "OR (r.state = 'CANCELLED' AND r.updated_at > :since)"
                : "WHERE (r.state = 'SCHEDULED' AND r.release_at > :now) OR r.state = 'DELAYED'";
        Timestamp now = Timestamp.from(clock.instant());
        Timestamp since = Timestamp.from(clock.instant().minus(PAST_WINDOW));
        long total = jdbc.sql("SELECT count(*) " + FROM + where).param("now", now).param("since", since)
                .query(Long.class).single();
        int early = releases.earlyMinutesSetting();
        List<CalendarItem> items = jdbc.sql("""
                        SELECT r.id, r.colourway_id, r.release_at, r.state, r.purchase_limit, r.members_only,
                               r.early_minutes, r.note, r.method, r.entry_opens_at, r.drawn_at, r.draw_closed_at, p.slug, p.name, b.name AS brand_name, cw.name AS colourway_name,
                               cw.style_code, cw.price, cw.currency, cw.available, %s
                        %s %s
                        ORDER BY r.release_at %s, r.id
                        LIMIT :limit OFFSET :offset
                        """.formatted(ImageUrls.columns("i", "img"), FROM, where, past ? "DESC" : "ASC"))
                .param("now", now).param("since", since).param("limit", size).param("offset", (p - 1L) * size)
                .query((rs, n) -> {
                    Release r = ReleaseService.release(rs, early);
                    return new CalendarItem(rs.getString("slug"), rs.getString("name"), rs.getString("brand_name"),
                            rs.getString("colourway_name"), rs.getString("style_code"), images.read(rs, "img"),
                            rs.getBigDecimal("price"), rs.getString("currency"), r.releaseAt(),
                            releases.status(r, rs.getInt("available")).name(), r.membersOnly(), r.purchaseLimit(), r.note(),
                            r.method(), r.entryOpensAt(), DrawService.phase(r, clock.instant()));
                })
                .list();
        return new CalendarPage(items, p, size, total);
    }

    /** The release panel of a product page, for this visitor (Elite window, members only, limit, reminders). */
    @Transactional(readOnly = true)
    public ProductReleaseView forProduct(String slug, Long userId) {
        Long productId = jdbc.sql("SELECT id FROM product WHERE slug = :s AND status IN ('ACTIVE', 'COMING_SOON')")
                .param("s", slug).query(Long.class).optional().orElseThrow(() -> ApiException.notFound("Product"));
        record Row(Release release, String styleCode, int available) {
        }
        int early = releases.earlyMinutesSetting();
        List<Row> rows = jdbc.sql("""
                        SELECT cw.style_code, cw.available, r.id, r.colourway_id, r.release_at, r.state, r.purchase_limit,
                               r.members_only, r.early_minutes, r.note, r.method, r.entry_opens_at, r.drawn_at, r.draw_closed_at
                        FROM product_release r JOIN colourway_listing cw ON cw.id = r.colourway_id
                        WHERE cw.product_id = :p ORDER BY cw.position, cw.id
                        """)
                .param("p", productId)
                .query((rs, n) -> new Row(ReleaseService.release(rs, early), rs.getString("style_code"), rs.getInt("available")))
                .list();
        Buyer buyer = releases.buyer(userId);
        String emailHash = releases.accountEmailHash(userId);
        Set<Long> reminders = userId == null ? Set.of() : Set.copyOf(jdbc.sql("""
                        SELECT a.colourway_id FROM stock_alert a JOIN colourway c ON c.id = a.colourway_id
                        WHERE a.user_id = :u AND a.kind = 'RELEASE' AND a.sent_at IS NULL AND c.product_id = :p
                        """).param("u", userId).param("p", productId).query(Long.class).list());
        List<ColourwayRelease> out = new ArrayList<>();
        for (Row row : rows) {
            Release r = row.release();
            Status status = releases.status(r, row.available());
            Access access = releases.access(r, buyer);
            int bought = userId == null ? 0 : releases.bought(r.id(), userId, emailHash, null);
            String reason = access.reason();
            boolean canBuy = access.open();
            if (canBuy && row.available() == 0) {
                canBuy = false;
                reason = "SOLD_OUT";
            } else if (canBuy && bought >= r.purchaseLimit()) {
                canBuy = false;
                reason = "OVER_LIMIT";
            }
            DrawService.MyEntry entry = r.draw() && userId != null ? draws.mine(r.id(), userId) : null;
            out.add(new ColourwayRelease(row.styleCode(), status.name(), r.releaseAt(), access.opensAt(), access.early(),
                    canBuy, reason, r.membersOnly(), r.purchaseLimit(), bought, reminders.contains(r.colourwayId()),
                    r.note(), r.method(), r.entryOpensAt(), DrawService.phase(r, clock.instant()), entry));
        }
        List<String> restock = userId == null ? List.of() : jdbc.sql("""
                        SELECT v.sku FROM stock_alert a JOIN product_variant v ON v.id = a.variant_id
                        JOIN colourway c ON c.id = a.colourway_id
                        WHERE a.user_id = :u AND a.kind = 'RESTOCK' AND a.sent_at IS NULL AND c.product_id = :p
                        ORDER BY v.sku
                        """).param("u", userId).param("p", productId).query(String.class).list();
        return new ProductReleaseView(out, restock, clock.instant());
    }
}
