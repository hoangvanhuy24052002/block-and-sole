package com.blockandsole.content;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.content.ContentAdminApi.MediaView;
import com.blockandsole.content.ContentAdminApi.SectionFr;
import com.blockandsole.content.ContentAdminApi.SectionInput;
import com.blockandsole.content.ContentAdminApi.SectionView;
import com.blockandsole.content.MediaAssetService.NewAsset;
import com.blockandsole.shared.config.CacheNames;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import com.blockandsole.shared.storage.StorageService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Homepage sections in the admin (spec section 8: "Admins can edit, schedule, reorder and hide sections").
 * Campaign blocks (hero, editorial, banner) are created and deleted; the product rails always exist and
 * can be renamed, scheduled or hidden. There is at most one hero. Every change is version-checked, audited
 * and clears the homepage cache after commit.
 */
@Service
public class ContentAdminService {

    static final Set<String> CAMPAIGN = Set.of("HERO", "EDITORIAL", "BANNER");
    static final int MAX_SECTIONS = 40;
    /** Store paths only, the same rule as the database check: homepage buttons never leave the store ("//site" would). */
    private static final Pattern CTA_HREF = Pattern.compile("^/(?!/)[A-Za-z0-9/_?=&.-]*$");

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final CacheManager caches;
    private final MediaAssetService media;
    private final StorageService storage;
    private final Clock clock;

    ContentAdminService(JdbcClient jdbc, AuditService audit, CacheManager caches, MediaAssetService media,
                        StorageService storage, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.caches = caches;
        this.media = media;
        this.storage = storage;
        this.clock = clock;
    }

    private static final String SELECT = """
            SELECT s.*, a.id AS a_id, a.storage_provider AS a_provider, a.storage_key AS a_key, a.url AS a_url,
                   a.width AS a_width, a.height AS a_height, a.alt_text AS a_alt, a.source AS a_source,
                   a.licence AS a_licence, a.credit AS a_credit, a.credit_url AS a_credit_url
            FROM content_section s LEFT JOIN media_asset a ON a.id = s.primary_asset_id
            """;

    @Transactional(readOnly = true)
    public List<SectionView> sections() {
        return jdbc.sql(SELECT + " ORDER BY s.position, s.id").query((rs, n) -> section(rs)).list();
    }

    @Transactional(readOnly = true)
    public SectionView section(long id) {
        return jdbc.sql(SELECT + " WHERE s.id = :id").param("id", id).query((rs, n) -> section(rs)).optional()
                .orElseThrow(() -> ApiException.notFound("Section"));
    }

    /** Adds a hero (when there is none), an editorial block or a banner, at the end of the page. */
    @Transactional
    public SectionView create(SectionInput in, long actorId) {
        if (!CAMPAIGN.contains(in.type())) {
            throw invalid("type", "Product lists are already on the homepage. Show or hide them instead.");
        }
        int count = jdbc.sql("SELECT count(*) FROM content_section").query(Integer.class).single();
        if (count >= MAX_SECTIONS) {
            throw new ApiException(ErrorCode.LIMIT_REACHED, "The homepage can hold " + MAX_SECTIONS + " sections.");
        }
        if (in.type().equals("HERO") && jdbc.sql("SELECT EXISTS (SELECT 1 FROM content_section WHERE section_type = 'HERO')")
                .query(Boolean.class).single()) {
            throw invalid("type", "The homepage already has a hero. Edit that one instead.");
        }
        Map<String, Object> fields = fields(in, in.type());
        String key = in.type().toLowerCase() + "-" + UUID.randomUUID().toString().substring(0, 8);
        long id = jdbc.sql("""
                        INSERT INTO content_section (section_key, section_type, position, visible, starts_at, ends_at,
                            eyebrow, headline, vertical_text, panel_title, body, cta_label, cta_href, primary_asset_id,
                            eyebrow_fr, headline_fr, vertical_text_fr, panel_title_fr, body_fr, cta_label_fr)
                        VALUES (:key, :type, (SELECT coalesce(max(position) + 1, 0) FROM content_section), :visible,
                            :starts, :ends, :eyebrow, :headline, :vertical, :panel, :body, :ctaLabel, :ctaHref, :asset,
                            :eyebrowFr, :headlineFr, :verticalFr, :panelFr, :bodyFr, :ctaLabelFr)
                        RETURNING id
                        """)
                .params(params(fields)).param("key", key).param("type", in.type()).query(Long.class).single();
        audit.record(actorId, new Change("section.create", "content_section", id,
                "Added homepage " + in.type().toLowerCase() + " \"" + in.headline().trim() + "\"", null, fields));
        evictHome();
        return section(id);
    }

    @Transactional
    public SectionView update(long id, SectionInput in, long actorId) {
        String type = lock(id, in.version());
        if (!type.equals(in.type())) {
            throw invalid("type", "A section's type can't change. Add a new section instead.");
        }
        Map<String, Object> before = snapshot(id);
        Map<String, Object> after = fields(in, type);
        jdbc.sql("""
                        UPDATE content_section SET visible = :visible, starts_at = :starts, ends_at = :ends,
                            eyebrow = :eyebrow, headline = :headline, vertical_text = :vertical, panel_title = :panel,
                            body = :body, cta_label = :ctaLabel, cta_href = :ctaHref, primary_asset_id = :asset,
                            eyebrow_fr = :eyebrowFr, headline_fr = :headlineFr, vertical_text_fr = :verticalFr,
                            panel_title_fr = :panelFr, body_fr = :bodyFr, cta_label_fr = :ctaLabelFr,
                            version = version + 1, updated_at = :now
                        WHERE id = :id
                        """)
                .params(params(after)).param("now", Timestamp.from(clock.instant())).param("id", id).update();
        if (!before.equals(after)) {
            audit.record(actorId, new Change("section.update", "content_section", id,
                    "Changed homepage section \"" + in.headline().trim() + "\"", before, after));
        }
        evictHome();
        return section(id);
    }

    @Transactional
    public void delete(long id, long version, long actorId) {
        String type = lock(id, version);
        if (!CAMPAIGN.contains(type)) {
            throw new ApiException(ErrorCode.IN_USE, "Product lists can't be deleted. Hide them instead.");
        }
        Map<String, Object> before = snapshot(id);
        jdbc.sql("DELETE FROM content_section WHERE id = :id").param("id", id).update();
        audit.record(actorId, new Change("section.delete", "content_section", id,
                "Deleted homepage section \"" + before.get("headline") + "\"", before, null));
        evictHome();
    }

    /** Sets the order of every section on the page; {@code ids} must list them all. */
    @Transactional
    public List<SectionView> order(List<Long> ids, long actorId) {
        List<Long> all = jdbc.sql("SELECT id FROM content_section ORDER BY id FOR UPDATE").query(Long.class).list();
        if (all.size() != ids.size() || !all.containsAll(ids)) {
            throw new ApiException(ErrorCode.STALE_VERSION, "The homepage changed since you opened it. Reload and try again.");
        }
        List<String> before = jdbc.sql("SELECT section_key FROM content_section ORDER BY position, id").query(String.class).list();
        for (int i = 0; i < ids.size(); i++) {
            jdbc.sql("UPDATE content_section SET position = :p, updated_at = now() WHERE id = :id")
                    .param("p", i).param("id", ids.get(i)).update();
        }
        List<String> after = jdbc.sql("SELECT section_key FROM content_section ORDER BY position, id").query(String.class).list();
        if (!before.equals(after)) {
            audit.record(actorId, new Change("section.reorder", "content_section", "home", "Reordered the homepage",
                    Map.of("order", before), Map.of("order", after)));
        }
        evictHome();
        return sections();
    }

    // --- photos ----------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<MediaView> mediaLibrary() {
        return jdbc.sql("""
                        SELECT id AS a_id, storage_provider AS a_provider, storage_key AS a_key, url AS a_url, width AS a_width,
                               height AS a_height, alt_text AS a_alt, source AS a_source, licence AS a_licence,
                               credit AS a_credit, credit_url AS a_credit_url
                        FROM media_asset ORDER BY created_at DESC, id DESC LIMIT 60
                        """)
                .query((rs, n) -> media(rs)).list();
    }

    /**
     * Stores a campaign photo after the same checks as product photos (real JPEG, PNG or WebP, size limits,
     * metadata removed). Alt text, source and licence are required: we only show photos we may use.
     */
    @Transactional
    public MediaView upload(byte[] bytes, NewAsset asset, long actorId) {
        List<FieldErrorDto> errors = new ArrayList<>();
        require(errors, "alt", asset.alt(), 300, "Describe the photo for people who can't see it.");
        require(errors, "source", asset.source(), 300, "Say where the photo comes from.");
        require(errors, "licence", asset.licence(), 300, "Say under which licence or permission we may use it.");
        if (asset.credit() != null && asset.credit().length() > 300) {
            errors.add(new FieldErrorDto("credit", "Size", "Use at most 300 characters."));
        }
        if (asset.creditUrl() != null && !asset.creditUrl().isBlank()
                && !asset.creditUrl().trim().matches("^https://[^\\s<>\"]{3,490}$")) {
            errors.add(new FieldErrorDto("creditUrl", "INVALID", "Use a full address starting with https://."));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.", errors);
        }
        NewAsset clean = new NewAsset(asset.alt().trim(), asset.source().trim(), asset.licence().trim(),
                blank(asset.credit()), blank(asset.creditUrl()));
        long id = media.addOrFind(bytes, clean);
        audit.record(actorId, new Change("media.upload", "media_asset", id, "Uploaded campaign photo \"" + clean.alt() + "\"",
                null, Map.of("alt", clean.alt(), "source", clean.source(), "licence", clean.licence())));
        return mediaLibrary().stream().filter(m -> m.id() == id).findFirst()
                .orElseGet(() -> jdbc.sql("""
                                SELECT id AS a_id, storage_provider AS a_provider, storage_key AS a_key, url AS a_url,
                                       width AS a_width, height AS a_height, alt_text AS a_alt, source AS a_source,
                                       licence AS a_licence, credit AS a_credit, credit_url AS a_credit_url
                                FROM media_asset WHERE id = :id""")
                        .param("id", id).query((rs, n) -> media(rs)).single());
    }

    // --- helpers ---------------------------------------------------------------------------------

    /** Checks the fields allowed for this type and returns what to store (unused fields cleared). */
    private Map<String, Object> fields(SectionInput in, String type) {
        List<FieldErrorDto> errors = new ArrayList<>();
        boolean campaign = CAMPAIGN.contains(type);
        boolean hero = type.equals("HERO");
        boolean photo = hero || type.equals("EDITORIAL");
        String ctaLabel = campaign ? blank(in.ctaLabel()) : null;
        String ctaHref = campaign ? blank(in.ctaHref()) : null;
        if ((ctaLabel == null) != (ctaHref == null)) {
            errors.add(new FieldErrorDto(ctaLabel == null ? "ctaLabel" : "ctaHref", "REQUIRED",
                    "Fill in both the button text and its link, or neither."));
        }
        if (ctaHref != null && !CTA_HREF.matcher(ctaHref).matches()) {
            errors.add(new FieldErrorDto("ctaHref", "INVALID", "Use a store path such as /sale or /men/running."));
        }
        if (in.startsAt() != null && in.endsAt() != null && !in.endsAt().isAfter(in.startsAt())) {
            errors.add(new FieldErrorDto("endsAt", "INVALID", "The end must be after the start."));
        }
        Long asset = photo ? in.primaryAssetId() : null;
        if (asset != null && !jdbc.sql("SELECT EXISTS (SELECT 1 FROM media_asset WHERE id = :id)").param("id", asset)
                .query(Boolean.class).single()) {
            errors.add(new FieldErrorDto("primaryAssetId", "NOT_FOUND", "This photo no longer exists. Choose another."));
        }
        SectionFr fr = in.fr() == null ? new SectionFr(null, null, null, null, null, null) : in.fr();
        for (var text : List.of(in.headline(), nz(in.eyebrow()), nz(in.body()), nz(in.verticalText()), nz(in.panelTitle()),
                nz(in.ctaLabel()), nz(fr.eyebrow()), nz(fr.headline()), nz(fr.verticalText()), nz(fr.panelTitle()),
                nz(fr.body()), nz(fr.ctaLabel()))) {
            if (text.contains("<") || text.contains(">")) {
                errors.add(new FieldErrorDto("headline", "INVALID", "Use plain text without < or >."));
                break;
            }
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.", errors);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("visible", in.visible());
        m.put("starts", in.startsAt() == null ? null : in.startsAt().toString());
        m.put("ends", in.endsAt() == null ? null : in.endsAt().toString());
        m.put("eyebrow", campaign && !type.equals("BANNER") ? blank(in.eyebrow()) : null);
        m.put("headline", in.headline().trim());
        m.put("vertical", hero ? blank(in.verticalText()) : null);
        m.put("panel", hero ? blank(in.panelTitle()) : null);
        m.put("body", blank(in.body()));
        m.put("ctaLabel", ctaLabel);
        m.put("ctaHref", ctaHref);
        m.put("asset", asset);
        // The French follows the same rules: a field the type doesn't use is cleared.
        m.put("eyebrowFr", campaign && !type.equals("BANNER") ? blank(fr.eyebrow()) : null);
        m.put("headlineFr", blank(fr.headline()));
        m.put("verticalFr", hero ? blank(fr.verticalText()) : null);
        m.put("panelFr", hero ? blank(fr.panelTitle()) : null);
        m.put("bodyFr", blank(fr.body()));
        m.put("ctaLabelFr", ctaLabel == null ? null : blank(fr.ctaLabel()));
        return m;
    }

    /** Turns the snapshot map into SQL parameters (times as timestamps). */
    private static Map<String, Object> params(Map<String, Object> fields) {
        Map<String, Object> p = new java.util.HashMap<>(fields);
        p.put("starts", fields.get("starts") == null ? null : Timestamp.from(Instant.parse((String) fields.get("starts"))));
        p.put("ends", fields.get("ends") == null ? null : Timestamp.from(Instant.parse((String) fields.get("ends"))));
        return p;
    }

    private Map<String, Object> snapshot(long id) {
        return jdbc.sql("SELECT * FROM content_section WHERE id = :id").param("id", id)
                .query((rs, n) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("visible", rs.getBoolean("visible"));
                    m.put("starts", rs.getTimestamp("starts_at") == null ? null : rs.getTimestamp("starts_at").toInstant().toString());
                    m.put("ends", rs.getTimestamp("ends_at") == null ? null : rs.getTimestamp("ends_at").toInstant().toString());
                    m.put("eyebrow", rs.getString("eyebrow"));
                    m.put("headline", rs.getString("headline"));
                    m.put("vertical", rs.getString("vertical_text"));
                    m.put("panel", rs.getString("panel_title"));
                    m.put("body", rs.getString("body"));
                    m.put("ctaLabel", rs.getString("cta_label"));
                    m.put("ctaHref", rs.getString("cta_href"));
                    m.put("asset", rs.getObject("primary_asset_id"));
                    m.put("eyebrowFr", rs.getString("eyebrow_fr"));
                    m.put("headlineFr", rs.getString("headline_fr"));
                    m.put("verticalFr", rs.getString("vertical_text_fr"));
                    m.put("panelFr", rs.getString("panel_title_fr"));
                    m.put("bodyFr", rs.getString("body_fr"));
                    m.put("ctaLabelFr", rs.getString("cta_label_fr"));
                    return m;
                }).single();
    }

    private String lock(long id, Long version) {
        var row = jdbc.sql("SELECT section_type, version FROM content_section WHERE id = :id FOR UPDATE").param("id", id)
                .query((rs, n) -> new Object[] {rs.getString("section_type"), rs.getLong("version")}).optional()
                .orElseThrow(() -> ApiException.notFound("Section"));
        if (version == null || version.longValue() != (long) row[1]) {
            throw new ApiException(ErrorCode.STALE_VERSION,
                    "Someone else changed this section since you opened it. Reload and try again.");
        }
        return (String) row[0];
    }

    private SectionView section(ResultSet rs) throws SQLException {
        Instant now = clock.instant();
        Instant starts = rs.getTimestamp("starts_at") == null ? null : rs.getTimestamp("starts_at").toInstant();
        Instant ends = rs.getTimestamp("ends_at") == null ? null : rs.getTimestamp("ends_at").toInstant();
        String status = !rs.getBoolean("visible") ? "HIDDEN"
                : ends != null && !now.isBefore(ends) ? "ENDED"
                : starts != null && now.isBefore(starts) ? "SCHEDULED" : "LIVE";
        String type = rs.getString("section_type");
        return new SectionView(rs.getLong("id"), rs.getString("section_key"), type, rs.getInt("position"),
                rs.getBoolean("visible"), starts, ends, status, rs.getString("eyebrow"), rs.getString("headline"),
                rs.getString("vertical_text"), rs.getString("panel_title"), rs.getString("body"), rs.getString("cta_label"),
                rs.getString("cta_href"), rs.getObject("a_id") == null ? null : media(rs), CAMPAIGN.contains(type),
                rs.getLong("version"), new SectionFr(rs.getString("eyebrow_fr"), rs.getString("headline_fr"),
                rs.getString("vertical_text_fr"), rs.getString("panel_title_fr"), rs.getString("body_fr"),
                rs.getString("cta_label_fr")));
    }

    private MediaView media(ResultSet rs) throws SQLException {
        String key = rs.getString("a_key");
        boolean sameProvider = storage.provider().name().equals(rs.getString("a_provider"));
        return new MediaView(rs.getLong("a_id"), sameProvider ? storage.url(key) : rs.getString("a_url"),
                rs.getInt("a_width"), rs.getInt("a_height"), rs.getString("a_alt"), rs.getString("a_source"),
                rs.getString("a_licence"), rs.getString("a_credit"), rs.getString("a_credit_url"));
    }

    private void evictHome() {
        Cache cache = caches.getCache(CacheNames.HOME);
        if (cache != null) {
            cache.clear();
        }
    }

    private static void require(List<FieldErrorDto> errors, String field, String value, int max, String message) {
        if (value == null || value.isBlank()) {
            errors.add(new FieldErrorDto(field, "NotBlank", message));
        } else if (value.length() > max) {
            errors.add(new FieldErrorDto(field, "Size", "Use at most " + max + " characters."));
        }
    }

    private static ApiException invalid(String field, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message, List.of(new FieldErrorDto(field, "INVALID", message)));
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }
}
