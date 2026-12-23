package com.blockandsole.review;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.catalog.ImageUrls;
import com.blockandsole.review.ReviewApi.FitSummary;
import com.blockandsole.review.ReviewApi.HideInput;
import com.blockandsole.review.ReviewApi.ModerationPage;
import com.blockandsole.review.ReviewApi.ModerationView;
import com.blockandsole.review.ReviewApi.MyReview;
import com.blockandsole.review.ReviewApi.PhotoView;
import com.blockandsole.review.ReviewApi.ReportInput;
import com.blockandsole.review.ReviewApi.ReportView;
import com.blockandsole.review.ReviewApi.ReviewInput;
import com.blockandsole.review.ReviewApi.ReviewPage;
import com.blockandsole.review.ReviewApi.ReviewView;
import com.blockandsole.review.ReviewApi.StarCount;
import com.blockandsole.review.ReviewApi.Summary;
import com.blockandsole.rewards.RewardsService;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.storage.ImageInspector;
import com.blockandsole.shared.storage.ImageInspector.InspectedImage;
import com.blockandsole.shared.storage.StorageService;
import com.blockandsole.shared.storage.StorageService.StoredFile;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reviews and ratings (spec section 13): one review per customer per product, with stars, text, fit and
 * photos; helpful votes; reports; moderation. Negative reviews are never hidden for being negative: only a
 * moderator hides a review, with a reason the author can see.
 */
@Service
public class ReviewService {

    private static final Logger log = LoggerFactory.getLogger(ReviewService.class);
    static final int MAX_PHOTOS = 4;
    static final int MAX_PAGE_SIZE = 20;

    /** Visible products only; drafts and archived products take no reviews. */
    private static final String VISIBLE_PRODUCT = "p.status IN ('ACTIVE', 'COMING_SOON')";

    /** Worked out on every read from a delivered or collected order of the product, never stored or sent in. */
    private static final String VERIFIED = """
            EXISTS (SELECT 1 FROM customer_order o JOIN order_item oi ON oi.order_id = o.id
                    JOIN product_variant v ON v.id = oi.variant_id JOIN colourway c ON c.id = v.colourway_id
                    WHERE o.user_id = r.user_id AND c.product_id = r.product_id AND o.status IN ('DELIVERED', 'COLLECTED'))
            """;

    private final JdbcClient jdbc;
    private final ImageInspector inspector;
    private final StorageService storage;
    private final ImageUrls images;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final AuditService audit;
    private final RewardsService rewards;

    ReviewService(JdbcClient jdbc, ImageInspector inspector, StorageService storage, ImageUrls images,
                  TransactionTemplate tx, Clock clock, AuditService audit, RewardsService rewards) {
        this.rewards = rewards;
        this.jdbc = jdbc;
        this.inspector = inspector;
        this.storage = storage;
        this.images = images;
        this.tx = tx;
        this.clock = clock;
        this.audit = audit;
    }

    /** Sort orders, written as {@code sort=helpful}. Fixed SQL, never built from input. */
    public enum Sort {
        NEWEST("newest", "r.created_at DESC, r.id DESC"),
        HELPFUL("helpful", "r.helpful_count DESC, r.created_at DESC, r.id DESC"),
        HIGHEST("highest", "r.rating DESC, r.created_at DESC, r.id DESC"),
        LOWEST("lowest", "r.rating ASC, r.created_at DESC, r.id DESC");

        final String param;
        final String orderBy;

        Sort(String param, String orderBy) {
            this.param = param;
            this.orderBy = orderBy;
        }

        static Sort parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return NEWEST;
            }
            for (Sort s : values()) {
                if (s.param.equals(raw)) {
                    return s;
                }
            }
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Unknown sort.");
        }
    }

    // --- reading -------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public ReviewPage page(String slug, String sortParam, Integer stars, boolean withPhotos, int page, int pageSize,
                           Long viewerId) {
        Sort sort = Sort.parse(sortParam);
        if (stars != null && (stars < 1 || stars > 5)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choose a rating from 1 to 5.");
        }
        int p = Math.max(1, page);
        int size = Math.min(MAX_PAGE_SIZE, Math.max(1, pageSize));
        long productId = productId(slug);
        String where = "r.product_id = :p AND r.status = 'PUBLISHED'"
                + (stars != null ? " AND r.rating = :stars" : "")
                + (withPhotos ? " AND EXISTS (SELECT 1 FROM review_image ri WHERE ri.review_id = r.id)" : "");
        List<ReviewView> items = jdbc.sql("""
                        SELECT r.*, %s AS verified,
                               EXISTS (SELECT 1 FROM loyalty_transaction lt WHERE lt.user_id = r.user_id
                                       AND lt.ref = 'review:' || r.product_id) AS rewarded,
                               (:viewer::BIGINT IS NOT NULL AND EXISTS (SELECT 1 FROM review_vote rv
                                 WHERE rv.review_id = r.id AND rv.user_id = :viewer)) AS voted
                        FROM product_review r WHERE %s ORDER BY %s LIMIT :limit OFFSET :offset
                        """.formatted(VERIFIED, where, sort.orderBy))
                .param("p", productId).param("stars", stars).param("viewer", viewerId)
                .param("limit", size).param("offset", (p - 1L) * size)
                .query((rs, n) -> review(rs, viewerId))
                .list();
        Map<Long, List<PhotoView>> photos = photos(items.stream().map(ReviewView::id).toList());
        items = items.stream().map(r -> withPhotos(r, photos.getOrDefault(r.id(), List.of()))).toList();
        long total = jdbc.sql("SELECT count(*) FROM product_review r WHERE " + where)
                .param("p", productId).param("stars", stars).query(Long.class).single();
        MyReview mine = viewerId == null ? null : mine(productId, viewerId).orElse(null);
        return new ReviewPage(summary(productId), items, p, size, total, mine, viewerId != null && mine == null);
    }

    private Summary summary(long productId) {
        Map<Integer, Integer> counts = new HashMap<>();
        int[] fit = new int[3];
        jdbc.sql("""
                        SELECT rating, fit, count(*) AS n FROM product_review
                        WHERE product_id = :p AND status = 'PUBLISHED' GROUP BY rating, fit
                        """)
                .param("p", productId)
                .query(rs -> {
                    int n = rs.getInt("n");
                    counts.merge(rs.getInt("rating"), n, Integer::sum);
                    String f = rs.getString("fit");
                    if ("SMALL".equals(f)) {
                        fit[0] += n;
                    } else if ("TRUE".equals(f)) {
                        fit[1] += n;
                    } else if ("LARGE".equals(f)) {
                        fit[2] += n;
                    }
                });
        int count = 0;
        int sum = 0;
        List<StarCount> distribution = new ArrayList<>();
        for (int stars = 5; stars >= 1; stars--) {
            int n = counts.getOrDefault(stars, 0);
            distribution.add(new StarCount(stars, n));
            count += n;
            sum += n * stars;
        }
        BigDecimal average = count == 0 ? BigDecimal.ZERO
                : BigDecimal.valueOf(sum).divide(BigDecimal.valueOf(count), 1, RoundingMode.HALF_UP);
        return new Summary(average, count, distribution, new FitSummary(fit[0], fit[1], fit[2]));
    }

    /** The customer's reviews, newest first, including hidden ones with the reason. */
    @Transactional(readOnly = true)
    public List<MyReview> mine(long userId) {
        List<MyReview> list = jdbc.sql(MY_REVIEW + " WHERE r.user_id = :u ORDER BY r.created_at DESC LIMIT 200")
                .param("u", userId).query((rs, n) -> myReview(rs, List.of())).list();
        Map<Long, List<PhotoView>> photos = photos(list.stream().map(MyReview::id).toList());
        return list.stream().map(m -> withPhotos(m, photos.getOrDefault(m.id(), List.of()))).toList();
    }

    private Optional<MyReview> mine(long productId, long userId) {
        return jdbc.sql(MY_REVIEW + " WHERE r.user_id = :u AND r.product_id = :p")
                .param("u", userId).param("p", productId)
                .query((rs, n) -> myReview(rs, List.of())).optional()
                .map(m -> withPhotos(m, photos(List.of(m.id())).getOrDefault(m.id(), List.of())));
    }

    private static final String MY_REVIEW = """
            SELECT r.id, r.rating, r.title, r.body, r.fit, r.size_label, r.status, r.hidden_reason, r.created_at,
                   p.name AS product_name, CASE WHEN p.status IN ('ACTIVE', 'COMING_SOON') THEN p.slug END AS slug
            FROM product_review r JOIN product p ON p.id = r.product_id
            """;

    // --- writing -------------------------------------------------------------------------------

    @Transactional
    public MyReview create(String slug, long userId, ReviewInput in) {
        long productId = productId(slug);
        String author = jdbc.sql("SELECT first_name || ' ' || left(last_name, 1) || '.' FROM app_user WHERE id = :u")
                .param("u", userId).query(String.class).single();
        boolean hidden;
        try {
            // A moderator's decision on this customer's earlier, deleted review moves to this one (I27).
            hidden = jdbc.sql("""
                            WITH earlier AS (
                                DELETE FROM hidden_review_memory WHERE product_id = :p AND user_id = :u
                                RETURNING hidden_reason, moderated_by, moderated_at)
                            INSERT INTO product_review (product_id, user_id, author_name, rating, title, body, fit, size_label,
                                                        status, hidden_reason, moderated_by, moderated_at)
                            SELECT :p, :u, :author, :rating, :title, :body, :fit, :size,
                                   CASE WHEN e.hidden_reason IS NULL THEN 'PUBLISHED' ELSE 'HIDDEN' END,
                                   e.hidden_reason, e.moderated_by, e.moderated_at
                            FROM (VALUES (1)) one LEFT JOIN earlier e ON TRUE
                            RETURNING status = 'HIDDEN'
                            """)
                    .param("p", productId).param("u", userId).param("author", author).param("rating", in.rating())
                    .param("title", clean(in.title())).param("body", clean(in.body())).param("fit", in.fit())
                    .param("size", blankToNull(in.size()))
                    .query(Boolean.class).single();
        } catch (DuplicateKeyException e) {
            throw new ApiException(ErrorCode.CONFLICT, "You have already reviewed this product. Edit your review instead.");
        }
        log.info("Account {} reviewed product {}", userId, productId);
        if (!hidden && verifiedBuyer(userId, productId)) {
            // Points never depend on the rating (spec section 16); once per product, a few a month.
            String name = jdbc.sql("SELECT name FROM product WHERE id = :p").param("p", productId).query(String.class).single();
            rewards.reviewed(userId, productId, name);
        }
        return mine(productId, userId).orElseThrow();
    }

    @Transactional
    public MyReview update(long reviewId, long userId, ReviewInput in) {
        long productId = ownProduct(reviewId, userId);
        jdbc.sql("""
                        UPDATE product_review SET rating = :rating, title = :title, body = :body, fit = :fit, size_label = :size,
                            updated_at = :now WHERE id = :id
                        """)
                .param("rating", in.rating()).param("title", clean(in.title())).param("body", clean(in.body()))
                .param("fit", in.fit()).param("size", blankToNull(in.size()))
                .param("now", Timestamp.from(clock.instant())).param("id", reviewId).update();
        return mine(productId, userId).orElseThrow();
    }

    /**
     * Deletes the customer's review; its photo files are removed after the rows are gone. If a moderator had hidden it,
     * the decision is kept for the next review of the same product (I27).
     */
    public void delete(long reviewId, long userId) {
        List<String> keys = tx.execute(s -> {
            ownProduct(reviewId, userId);
            List<String> stored = jdbc.sql("SELECT storage_key FROM review_image WHERE review_id = :id")
                    .param("id", reviewId).query(String.class).list();
            jdbc.sql("""
                            INSERT INTO hidden_review_memory (product_id, user_id, hidden_reason, moderated_by, moderated_at)
                            SELECT product_id, user_id, hidden_reason, moderated_by, moderated_at FROM product_review
                            WHERE id = :id AND status = 'HIDDEN'
                            ON CONFLICT (product_id, user_id) DO UPDATE SET hidden_reason = EXCLUDED.hidden_reason,
                                moderated_by = EXCLUDED.moderated_by, moderated_at = EXCLUDED.moderated_at
                            """)
                    .param("id", reviewId).update();
            jdbc.sql("DELETE FROM product_review WHERE id = :id").param("id", reviewId).update();
            return stored;
        });
        removeFiles(keys);
    }

    /**
     * Adds a photo after the same checks as product images (spec section 7): real JPG, PNG or WebP content,
     * size and dimension limits, location metadata removed; phone photos are turned upright. At most {@value #MAX_PHOTOS} per review.
     */
    public PhotoView addPhoto(long reviewId, long userId, byte[] bytes) {
        Integer count = tx.execute(s -> {
            ownProduct(reviewId, userId);
            return jdbc.sql("SELECT count(*) FROM review_image WHERE review_id = :id").param("id", reviewId)
                    .query(Integer.class).single();
        });
        if (count != null && count >= MAX_PHOTOS) {
            throw new ApiException(ErrorCode.CONFLICT, "A review can have up to " + MAX_PHOTOS + " photos.");
        }
        InspectedImage image = inspector.inspectCustomerPhoto(bytes);
        String key = "reviews/" + reviewId + "/" + image.sha256().substring(0, 24) + "." + image.format().extension();
        StoredFile file = storage.store(key, image.bytes(), image.format());
        Long id = tx.execute(s -> {
            // Checked again under the row lock: two uploads at once cannot pass the limit.
            jdbc.sql("SELECT id FROM product_review WHERE id = :id FOR UPDATE").param("id", reviewId).query(Long.class).single();
            int now = jdbc.sql("SELECT count(*) FROM review_image WHERE review_id = :id").param("id", reviewId)
                    .query(Integer.class).single();
            if (now >= MAX_PHOTOS) {
                return null;
            }
            return jdbc.sql("""
                            INSERT INTO review_image (review_id, provider, storage_key, url, format, width, height, file_size, position)
                            VALUES (:r, :prov, :key, :url, :format, :w, :h, :size, :pos) RETURNING id
                            """)
                    .param("r", reviewId).param("prov", file.provider().name()).param("key", file.key())
                    .param("url", file.url()).param("format", image.format().id()).param("w", image.width())
                    .param("h", image.height()).param("size", image.bytes().length).param("pos", now)
                    .query(Long.class).single();
        });
        if (id == null) {
            throw new ApiException(ErrorCode.CONFLICT, "A review can have up to " + MAX_PHOTOS + " photos.");
        }
        return photo(id, file.provider().name(), file.key(), file.url(), image.width(), image.height());
    }

    public void deletePhoto(long reviewId, long photoId, long userId) {
        String key = tx.execute(s -> {
            ownProduct(reviewId, userId);
            return jdbc.sql("DELETE FROM review_image WHERE id = :id AND review_id = :r RETURNING storage_key")
                    .param("id", photoId).param("r", reviewId).query(String.class).optional()
                    .orElseThrow(() -> ApiException.notFound("Photo"));
        });
        removeFiles(List.of(key));
    }

    /** "Helpful" once per account; not on your own review. Returns the new count. */
    @Transactional
    public int vote(long reviewId, long userId, boolean helpful) {
        Long author = jdbc.sql("SELECT user_id FROM product_review WHERE id = :id AND status = 'PUBLISHED' FOR UPDATE")
                .param("id", reviewId).query(Long.class).optional()
                .orElseThrow(() -> ApiException.notFound("Review"));
        if (author != null && author == userId) {
            throw new ApiException(ErrorCode.CONFLICT, "You can't vote on your own review.");
        }
        int changed = helpful
                ? jdbc.sql("INSERT INTO review_vote (review_id, user_id) VALUES (:r, :u) ON CONFLICT DO NOTHING")
                        .param("r", reviewId).param("u", userId).update()
                : jdbc.sql("DELETE FROM review_vote WHERE review_id = :r AND user_id = :u")
                        .param("r", reviewId).param("u", userId).update();
        return jdbc.sql("UPDATE product_review SET helpful_count = helpful_count + :d WHERE id = :id RETURNING helpful_count")
                .param("d", helpful ? changed : -changed).param("id", reviewId).query(Integer.class).single();
    }

    /** Reports a review for moderators. Once per account; the review stays up until a moderator decides. */
    @Transactional
    public void report(long reviewId, long userId, ReportInput in) {
        Long author = jdbc.sql("SELECT user_id FROM product_review WHERE id = :id AND status = 'PUBLISHED' FOR UPDATE")
                .param("id", reviewId).query(Long.class).optional()
                .orElseThrow(() -> ApiException.notFound("Review"));
        if (author != null && author == userId) {
            throw new ApiException(ErrorCode.CONFLICT, "You can't report your own review.");
        }
        int added = jdbc.sql("""
                        INSERT INTO review_report (review_id, user_id, reason, note) VALUES (:r, :u, :reason, :note)
                        ON CONFLICT (review_id, user_id) WHERE user_id IS NOT NULL DO NOTHING
                        """)
                .param("r", reviewId).param("u", userId).param("reason", in.reason())
                .param("note", blankToNull(in.note() == null ? null : clean(in.note()))).update();
        if (added == 1) {
            jdbc.sql("UPDATE product_review SET open_reports = open_reports + 1 WHERE id = :id").param("id", reviewId).update();
            log.info("Review {} reported ({})", reviewId, in.reason());
        }
    }

    // --- moderation ----------------------------------------------------------------------------

    /** Reviews with open reports first, then hidden ones. */
    @Transactional(readOnly = true)
    public ModerationPage queue(String filter, int page, int pageSize) {
        int p = Math.max(1, page);
        int size = Math.min(50, Math.max(1, pageSize));
        String where = switch (filter == null ? "reported" : filter) {
            case "reported" -> "r.open_reports > 0";
            case "hidden" -> "r.status = 'HIDDEN'";
            case "all" -> "TRUE";
            default -> throw new ApiException(ErrorCode.VALIDATION_FAILED, "Unknown filter.");
        };
        List<ModerationView> items = jdbc.sql("""
                        SELECT r.*, p.name AS product_name, p.slug FROM product_review r JOIN product p ON p.id = r.product_id
                        WHERE %s ORDER BY r.open_reports DESC, r.created_at DESC, r.id DESC LIMIT :limit OFFSET :offset
                        """.formatted(where))
                .param("limit", size).param("offset", (p - 1L) * size)
                .query((rs, n) -> new ModerationView(rs.getLong("id"), rs.getString("product_name"), rs.getString("slug"),
                        rs.getInt("rating"), rs.getString("title"), rs.getString("body"), rs.getString("author_name"),
                        rs.getString("status"), rs.getString("hidden_reason"), rs.getInt("open_reports"),
                        rs.getTimestamp("created_at").toInstant(), new ArrayList<>()))
                .list();
        // One query for the reports of the whole page (no query per review).
        Map<Long, List<ReportView>> byReview = reports(items.stream().map(ModerationView::id).toList());
        items = items.stream().map(v -> new ModerationView(v.id(), v.productName(), v.productSlug(), v.rating(), v.title(),
                v.body(), v.author(), v.status(), v.hiddenReason(), v.openReports(), v.createdAt(),
                byReview.getOrDefault(v.id(), List.of()))).toList();
        long total = jdbc.sql("SELECT count(*) FROM product_review r WHERE " + where).query(Long.class).single();
        return new ModerationPage(items, p, size, total);
    }

    /** Hides a review with a reason its author sees; its open reports are closed. */
    @Transactional
    public void hide(long reviewId, long moderatorId, HideInput in) {
        moderate(reviewId, moderatorId, "HIDDEN", clean(in.reason()));
    }

    /** Puts a hidden review back up. */
    @Transactional
    public void restore(long reviewId, long moderatorId) {
        moderate(reviewId, moderatorId, "PUBLISHED", null);
    }

    /** Keeps the review up and closes its reports. */
    @Transactional
    public void dismissReports(long reviewId, long moderatorId) {
        ModerationState before = lockReview(reviewId);
        resolveReports(reviewId);
        audit.record(moderatorId, new Change("review.dismiss-reports", "review", reviewId,
                "Dismissed " + before.openReports() + " report(s) on a review of " + before.productName(),
                before.snapshot(), new ModerationSnapshot(before.status(), before.hiddenReason(), 0)));
        log.info("Moderator {} dismissed the reports on review {}", moderatorId, reviewId);
    }

    private void moderate(long reviewId, long moderatorId, String status, String reason) {
        ModerationState before = lockReview(reviewId);
        jdbc.sql("""
                        UPDATE product_review SET status = :s, hidden_reason = :reason, moderated_by = :m, moderated_at = :now
                        WHERE id = :id
                        """)
                .param("s", status).param("reason", reason).param("m", moderatorId)
                .param("now", Timestamp.from(clock.instant())).param("id", reviewId).update();
        resolveReports(reviewId);
        audit.record(moderatorId, new Change("HIDDEN".equals(status) ? "review.hide" : "review.restore", "review",
                reviewId, ("HIDDEN".equals(status) ? "Hid" : "Restored") + " a review of " + before.productName(),
                before.snapshot(), new ModerationSnapshot(status, reason, 0)));
        log.info("Moderator {} set review {} to {}", moderatorId, reviewId, status);
    }

    private void resolveReports(long reviewId) {
        jdbc.sql("UPDATE review_report SET resolved_at = :now WHERE review_id = :id AND resolved_at IS NULL")
                .param("now", Timestamp.from(clock.instant())).param("id", reviewId).update();
        jdbc.sql("UPDATE product_review SET open_reports = 0 WHERE id = :id").param("id", reviewId).update();
    }

    /** Locks the review and returns its moderation state, for the audit log. */
    private ModerationState lockReview(long reviewId) {
        return jdbc.sql("""
                        SELECT r.status, r.hidden_reason, r.open_reports, p.name
                        FROM product_review r JOIN product p ON p.id = r.product_id
                        WHERE r.id = :id FOR UPDATE OF r
                        """)
                .param("id", reviewId)
                .query((rs, n) -> new ModerationState(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getString(4)))
                .optional().orElseThrow(() -> ApiException.notFound("Review"));
    }

    private record ModerationState(String status, String hiddenReason, int openReports, String productName) {
        ModerationSnapshot snapshot() {
            return new ModerationSnapshot(status, hiddenReason, openReports);
        }
    }

    /** What the audit log keeps of a moderation decision: never the review text or the author. */
    record ModerationSnapshot(String status, String hiddenReason, int openReports) {
    }

    private Map<Long, List<ReportView>> reports(List<Long> reviewIds) {
        Map<Long, List<ReportView>> out = new HashMap<>();
        if (reviewIds.isEmpty()) {
            return out;
        }
        jdbc.sql("""
                        SELECT review_id, reason, note, created_at, resolved_at FROM review_report
                        WHERE review_id IN (:ids) ORDER BY created_at DESC
                        """)
                .param("ids", reviewIds)
                .query((rs, n) -> out.computeIfAbsent(rs.getLong("review_id"), k -> new ArrayList<>())
                        .add(new ReportView(rs.getString("reason"), rs.getString("note"),
                                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("resolved_at") != null)))
                .list();
        return out;
    }

    // --- helpers -------------------------------------------------------------------------------

    private long productId(String slug) {
        return jdbc.sql("SELECT p.id FROM product p WHERE p.slug = :s AND " + VISIBLE_PRODUCT)
                .param("s", slug).query(Long.class).optional().orElseThrow(() -> ApiException.notFound("Product"));
    }

    private boolean verifiedBuyer(long userId, long productId) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM customer_order o JOIN order_item oi ON oi.order_id = o.id
                            JOIN product_variant v ON v.id = oi.variant_id JOIN colourway c ON c.id = v.colourway_id
                            WHERE o.user_id = :u AND c.product_id = :p AND o.status IN ('DELIVERED', 'COLLECTED'))
                        """)
                .param("u", userId).param("p", productId).query(Boolean.class).single();
    }

    /** The review's product, if this account wrote it; 404 otherwise (another account's review is not revealed). */
    private long ownProduct(long reviewId, long userId) {
        return jdbc.sql("SELECT product_id FROM product_review WHERE id = :id AND user_id = :u FOR UPDATE")
                .param("id", reviewId).param("u", userId).query(Long.class).optional()
                .orElseThrow(() -> ApiException.notFound("Review"));
    }

    /** A deleted account's reviews stay, signed "Former customer" in the page's language (D113). */
    private static String author(ResultSet rs) throws SQLException {
        return rs.getBoolean("author_deleted")
                ? com.blockandsole.shared.i18n.Lang.ofRequest().t("Former customer", "Ancien client")
                : rs.getString("author_name");
    }

    private ReviewView review(ResultSet rs, Long viewerId) throws SQLException {
        Timestamp created = rs.getTimestamp("created_at");
        Timestamp updated = rs.getTimestamp("updated_at");
        Long author = (Long) rs.getObject("user_id");
        return new ReviewView(rs.getLong("id"), rs.getInt("rating"), rs.getString("title"), rs.getString("body"),
                rs.getString("fit"), rs.getString("size_label"), author(rs), rs.getBoolean("verified"),
                rs.getBoolean("demo"), rs.getInt("helpful_count"), rs.getBoolean("voted"),
                viewerId != null && viewerId.equals(author), created.toInstant(),
                updated.toInstant().isAfter(created.toInstant().plusSeconds(60)), List.of(), rs.getBoolean("rewarded"));
    }

    private static MyReview myReview(ResultSet rs, List<PhotoView> photos) throws SQLException {
        return new MyReview(rs.getLong("id"), rs.getString("product_name"), rs.getString("slug"), rs.getInt("rating"),
                rs.getString("title"), rs.getString("body"), rs.getString("fit"), rs.getString("size_label"),
                rs.getString("status"), rs.getString("hidden_reason"), rs.getTimestamp("created_at").toInstant(), photos);
    }

    private static ReviewView withPhotos(ReviewView r, List<PhotoView> photos) {
        return new ReviewView(r.id(), r.rating(), r.title(), r.body(), r.fit(), r.size(), r.author(), r.verifiedPurchase(),
                r.demo(), r.helpfulCount(), r.votedHelpful(), r.mine(), r.createdAt(), r.edited(), photos, r.rewarded());
    }

    private static MyReview withPhotos(MyReview m, List<PhotoView> photos) {
        return new MyReview(m.id(), m.productName(), m.productSlug(), m.rating(), m.title(), m.body(), m.fit(), m.size(),
                m.status(), m.hiddenReason(), m.createdAt(), photos);
    }

    private Map<Long, List<PhotoView>> photos(List<Long> reviewIds) {
        Map<Long, List<PhotoView>> out = new HashMap<>();
        if (reviewIds.isEmpty()) {
            return out;
        }
        jdbc.sql("""
                        SELECT id, review_id, provider, storage_key, url, width, height FROM review_image
                        WHERE review_id IN (:ids) ORDER BY review_id, position, id
                        """)
                .param("ids", reviewIds)
                .query(rs -> {
                    out.computeIfAbsent(rs.getLong("review_id"), k -> new ArrayList<>())
                            .add(photo(rs.getLong("id"), rs.getString("provider"), rs.getString("storage_key"),
                                    rs.getString("url"), rs.getInt("width"), rs.getInt("height")));
                });
        return out;
    }

    private PhotoView photo(long id, String provider, String key, String url, int width, int height) {
        var view = images.view(id, "REVIEW", provider, key, url, width, height, null, false, null);
        return new PhotoView(id, view.url(), view.srcSet(), width, height);
    }

    private void removeFiles(List<String> keys) {
        if (keys == null) {
            return;
        }
        for (String key : keys) {
            // The same photo added twice shares one file: it stays while the other copy needs it.
            if (jdbc.sql("SELECT count(*) FROM review_image WHERE storage_key = :k").param("k", key).query(Integer.class).single() > 0) {
                continue;
            }
            try {
                storage.delete(key);
            } catch (RuntimeException e) {
                // The rows are already gone; a leftover file is harmless and is logged for clean-up.
                log.warn("Could not delete review photo {}: {}", key, e.getMessage());
            }
        }
    }

    /** Plain text only: control characters (other than line breaks and tabs) are removed. */
    static String clean(String text) {
        return text == null ? null : text.replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", "").trim();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
