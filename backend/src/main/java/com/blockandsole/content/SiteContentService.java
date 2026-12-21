package com.blockandsole.content;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.content.ContentAdminApi.FaqInput;
import com.blockandsole.content.ContentAdminApi.FaqView;
import com.blockandsole.content.ContentAdminApi.FooterLinkInput;
import com.blockandsole.content.ContentAdminApi.FooterLinkView;
import com.blockandsole.content.ContentAdminApi.PageInput;
import com.blockandsole.content.ContentAdminApi.PageView;
import com.blockandsole.content.SiteContent.Faq;
import com.blockandsole.content.SiteContent.FaqItem;
import com.blockandsole.content.SiteContent.FaqTopic;
import com.blockandsole.content.SiteContent.Footer;
import com.blockandsole.content.SiteContent.FooterColumn;
import com.blockandsole.content.SiteContent.FooterLink;
import com.blockandsole.content.SiteContent.Page;
import com.blockandsole.shared.config.CacheDefinition;
import com.blockandsole.shared.config.CacheNames;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import com.blockandsole.shared.i18n.Lang;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The FAQ, footer links and policy pages (spec sections 8 and 14). All text is plain: the storefront renders
 * it as text, never as HTML, so nothing needs sanitising. Every change is version-checked and audited, and
 * clears the public cache after commit.
 */
@Service
public class SiteContentService {

    static final List<String> TOPICS = List.of("ORDERS", "SHIPPING", "PAYMENT", "RETURNS", "SIZING", "PRODUCTS", "ACCOUNT");
    static final List<String> COLUMNS = List.of("SHOP", "HELP", "ABOUT");
    static final int MAX_FAQ = 200;
    static final int MAX_LINKS_PER_COLUMN = 12;
    /** A store path or an https address; the same rule as the database check. */
    static final Pattern HREF = Pattern.compile("^(/[A-Za-z0-9/_?=&.-]*|https://[^\\s<>\"]+)$");

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final CacheManager caches;

    SiteContentService(JdbcClient jdbc, AuditService audit, CacheManager caches) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.caches = caches;
    }

    // --- public ----------------------------------------------------------------------------------

    @Cacheable(cacheNames = CacheNames.FAQ, key = "T(com.blockandsole.shared.i18n.Lang).ofRequest()")
    @Transactional(readOnly = true)
    public Faq faq() {
        Map<String, List<FaqItem>> byTopic = new LinkedHashMap<>();
        TOPICS.forEach(t -> byTopic.put(t, new ArrayList<>()));
        Lang l = Lang.ofRequest();
        jdbc.sql("SELECT id, topic, %s AS question, %s AS answer, %s AS fell_back FROM faq_entry WHERE visible ORDER BY position, id"
                        .formatted(l.col("question"), l.col("answer"), l.fellBack("question") + " OR " + l.fellBack("answer")))
                .query((rs, n) -> byTopic.get(rs.getString("topic"))
                        .add(new FaqItem(rs.getLong("id"), rs.getString("question"), rs.getString("answer"),
                                Lang.marker(rs.getBoolean("fell_back")))))
                .list();
        return new Faq(byTopic.entrySet().stream().filter(e -> !e.getValue().isEmpty())
                .map(e -> new FaqTopic(e.getKey(), List.copyOf(e.getValue()))).toList());
    }

    @Cacheable(cacheNames = CacheNames.FOOTER, key = "T(com.blockandsole.shared.i18n.Lang).ofRequest()")
    @Transactional(readOnly = true)
    public Footer footer() {
        Map<String, List<FooterLink>> byColumn = new LinkedHashMap<>();
        COLUMNS.forEach(c -> byColumn.put(c, new ArrayList<>()));
        Lang l = Lang.ofRequest();
        jdbc.sql("SELECT column_key, %s AS label, href, %s AS fell_back FROM footer_link WHERE visible ORDER BY position, id"
                        .formatted(l.col("label"), l.fellBack("label")))
                .query((rs, n) -> byColumn.get(rs.getString("column_key"))
                        .add(new FooterLink(rs.getString("label"), rs.getString("href"), Lang.marker(rs.getBoolean("fell_back")))))
                .list();
        return new Footer(byColumn.entrySet().stream().filter(e -> !e.getValue().isEmpty())
                .map(e -> new FooterColumn(e.getKey(), List.copyOf(e.getValue()))).toList());
    }

    @Cacheable(cacheNames = CacheNames.PAGE, key = "#slug + ':' + T(com.blockandsole.shared.i18n.Lang).ofRequest().code()")
    @Transactional(readOnly = true)
    public Page page(String slug) {
        Lang l = Lang.ofRequest();
        // A page shows its French only when both title and body have French; half a translation reads worse.
        boolean fr = l.fr();
        return jdbc.sql(("SELECT slug, title, body, title_fr, body_fr, legal_reviewed, updated_at FROM content_page WHERE slug = :slug"))
                .param("slug", slug)
                .query((rs, n) -> {
                    boolean has = fr && notBlank(rs.getString("title_fr")) && notBlank(rs.getString("body_fr"));
                    return new Page(rs.getString("slug"), has ? rs.getString("title_fr") : rs.getString("title"),
                            has ? rs.getString("body_fr") : rs.getString("body"), rs.getBoolean("legal_reviewed"),
                            rs.getTimestamp("updated_at").toInstant(), Lang.marker(fr && !has));
                })
                .optional().orElseThrow(() -> ApiException.notFound("Page"));
    }

    // --- FAQ -------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<FaqView> faqEntries() {
        return jdbc.sql("SELECT * FROM faq_entry ORDER BY array_position(:topics, topic::text), position, id")
                .param("topics", TOPICS.toArray(String[]::new))
                .query((rs, n) -> new FaqView(rs.getLong("id"), rs.getString("topic"), rs.getString("question"),
                        rs.getString("answer"), rs.getInt("position"), rs.getBoolean("visible"), rs.getLong("version"),
                        rs.getString("question_fr"), rs.getString("answer_fr")))
                .list();
    }

    @Transactional
    public FaqView createFaq(FaqInput in, long actorId) {
        int count = jdbc.sql("SELECT count(*) FROM faq_entry").query(Integer.class).single();
        if (count >= MAX_FAQ) {
            throw new ApiException(ErrorCode.LIMIT_REACHED, "The FAQ can hold " + MAX_FAQ + " questions.");
        }
        checkText("answer", in.answer());
        checkText("answerFr", in.answerFr());
        long id = jdbc.sql("""
                        INSERT INTO faq_entry (topic, question, answer, visible, position, question_fr, answer_fr)
                        VALUES (:topic, :question, :answer, :visible,
                                (SELECT coalesce(max(position) + 1, 0) FROM faq_entry WHERE topic = :topic),
                                :questionFr, :answerFr)
                        RETURNING id
                        """)
                .params(faqFields(in)).query(Long.class).single();
        audit.record(actorId, new Change("faq.create", "faq", id, "Added FAQ: " + in.question().trim(), null, faqFields(in)));
        evict(CacheNames.FAQ);
        return faqEntry(id);
    }

    @Transactional
    public FaqView updateFaq(long id, FaqInput in, long actorId) {
        FaqView before = lockFaq(id, in.version());
        checkText("answer", in.answer());
        checkText("answerFr", in.answerFr());
        boolean moved = !before.topic().equals(in.topic());
        jdbc.sql("""
                        UPDATE faq_entry SET topic = :topic, question = :question, answer = :answer, visible = :visible,
                            question_fr = :questionFr, answer_fr = :answerFr,
                            position = CASE WHEN :moved THEN (SELECT coalesce(max(position) + 1, 0) FROM faq_entry
                                WHERE topic = :topic) ELSE position END,
                            version = version + 1, updated_at = now()
                        WHERE id = :id
                        """)
                .params(faqFields(in)).param("moved", moved).param("id", id).update();
        audit.record(actorId, new Change("faq.update", "faq", id, "Changed FAQ: " + in.question().trim(),
                Map.of("topic", before.topic(), "question", before.question(), "answer", before.answer(),
                        "visible", before.visible()), faqFields(in)));
        evict(CacheNames.FAQ);
        return faqEntry(id);
    }

    @Transactional
    public void deleteFaq(long id, long version, long actorId) {
        FaqView before = lockFaq(id, version);
        jdbc.sql("DELETE FROM faq_entry WHERE id = :id").param("id", id).update();
        audit.record(actorId, new Change("faq.delete", "faq", id, "Deleted FAQ: " + before.question(),
                Map.of("topic", before.topic(), "question", before.question()), null));
        evict(CacheNames.FAQ);
    }

    /** Sets the order of the questions in one topic; {@code ids} must be exactly that topic's questions. */
    @Transactional
    public List<FaqView> orderFaq(List<Long> ids, long actorId) {
        List<String> topics = jdbc.sql("SELECT DISTINCT topic FROM faq_entry WHERE id IN (:ids)").param("ids", ids)
                .query(String.class).list();
        if (topics.size() != 1) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Order questions within one topic.");
        }
        reorder("faq_entry", "topic", topics.get(0), ids);
        audit.record(actorId, new Change("faq.reorder", "faq", topics.get(0), "Reordered FAQ topic " + topics.get(0), null,
                Map.of("ids", ids)));
        evict(CacheNames.FAQ);
        return faqEntries();
    }

    private FaqView faqEntry(long id) {
        return faqEntries().stream().filter(f -> f.id() == id).findFirst().orElseThrow(() -> ApiException.notFound("Question"));
    }

    private FaqView lockFaq(long id, Long version) {
        Long current = jdbc.sql("SELECT version FROM faq_entry WHERE id = :id FOR UPDATE").param("id", id)
                .query(Long.class).optional().orElseThrow(() -> ApiException.notFound("Question"));
        stale(version, current, "question");
        return faqEntry(id);
    }

    private static Map<String, Object> faqFields(FaqInput in) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("topic", in.topic());
        m.put("question", in.question().trim());
        m.put("answer", in.answer().trim());
        m.put("visible", in.visible());
        m.put("questionFr", blankToNull(in.questionFr()));
        m.put("answerFr", blankToNull(in.answerFr()));
        return m;
    }

    // --- footer ----------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<FooterLinkView> footerLinks() {
        return jdbc.sql("SELECT * FROM footer_link ORDER BY array_position(:columns, column_key::text), position, id")
                .param("columns", COLUMNS.toArray(String[]::new))
                .query((rs, n) -> new FooterLinkView(rs.getLong("id"), rs.getString("column_key"), rs.getString("label"),
                        rs.getString("href"), rs.getInt("position"), rs.getBoolean("visible"), rs.getLong("version"),
                        rs.getString("label_fr")))
                .list();
    }

    @Transactional
    public FooterLinkView createLink(FooterLinkInput in, long actorId) {
        checkHref(in.href());
        int count = jdbc.sql("SELECT count(*) FROM footer_link WHERE column_key = :c").param("c", in.column())
                .query(Integer.class).single();
        if (count >= MAX_LINKS_PER_COLUMN) {
            throw new ApiException(ErrorCode.LIMIT_REACHED, "A footer column can hold " + MAX_LINKS_PER_COLUMN + " links.");
        }
        long id = jdbc.sql("""
                        INSERT INTO footer_link (column_key, label, href, visible, position, label_fr)
                        VALUES (:column, :label, :href, :visible,
                                (SELECT coalesce(max(position) + 1, 0) FROM footer_link WHERE column_key = :column), :labelFr)
                        RETURNING id
                        """)
                .params(linkFields(in)).query(Long.class).single();
        audit.record(actorId, new Change("footer-link.create", "footer_link", id, "Added footer link " + in.label().trim(),
                null, linkFields(in)));
        evict(CacheNames.FOOTER);
        return link(id);
    }

    @Transactional
    public FooterLinkView updateLink(long id, FooterLinkInput in, long actorId) {
        FooterLinkView before = lockLink(id, in.version());
        checkHref(in.href());
        boolean moved = !before.column().equals(in.column());
        jdbc.sql("""
                        UPDATE footer_link SET column_key = :column, label = :label, href = :href, visible = :visible,
                            label_fr = :labelFr,
                            position = CASE WHEN :moved THEN (SELECT coalesce(max(position) + 1, 0) FROM footer_link
                                WHERE column_key = :column) ELSE position END,
                            version = version + 1, updated_at = now()
                        WHERE id = :id
                        """)
                .params(linkFields(in)).param("moved", moved).param("id", id).update();
        audit.record(actorId, new Change("footer-link.update", "footer_link", id, "Changed footer link " + in.label().trim(),
                Map.of("column", before.column(), "label", before.label(), "href", before.href(), "visible", before.visible()),
                linkFields(in)));
        evict(CacheNames.FOOTER);
        return link(id);
    }

    @Transactional
    public void deleteLink(long id, long version, long actorId) {
        FooterLinkView before = lockLink(id, version);
        jdbc.sql("DELETE FROM footer_link WHERE id = :id").param("id", id).update();
        audit.record(actorId, new Change("footer-link.delete", "footer_link", id, "Deleted footer link " + before.label(),
                Map.of("column", before.column(), "label", before.label(), "href", before.href()), null));
        evict(CacheNames.FOOTER);
    }

    @Transactional
    public List<FooterLinkView> orderLinks(List<Long> ids, long actorId) {
        List<String> columns = jdbc.sql("SELECT DISTINCT column_key FROM footer_link WHERE id IN (:ids)").param("ids", ids)
                .query(String.class).list();
        if (columns.size() != 1) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Order links within one column.");
        }
        reorder("footer_link", "column_key", columns.get(0), ids);
        audit.record(actorId, new Change("footer-link.reorder", "footer_link", columns.get(0),
                "Reordered footer column " + columns.get(0), null, Map.of("ids", ids)));
        evict(CacheNames.FOOTER);
        return footerLinks();
    }

    private FooterLinkView link(long id) {
        return footerLinks().stream().filter(l -> l.id() == id).findFirst().orElseThrow(() -> ApiException.notFound("Link"));
    }

    private FooterLinkView lockLink(long id, Long version) {
        Long current = jdbc.sql("SELECT version FROM footer_link WHERE id = :id FOR UPDATE").param("id", id)
                .query(Long.class).optional().orElseThrow(() -> ApiException.notFound("Link"));
        stale(version, current, "link");
        return link(id);
    }

    private static Map<String, Object> linkFields(FooterLinkInput in) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("column", in.column());
        m.put("label", in.label().trim());
        m.put("href", in.href().trim());
        m.put("visible", in.visible());
        m.put("labelFr", blankToNull(in.labelFr()));
        return m;
    }

    // --- policy pages ----------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<PageView> pages() {
        return jdbc.sql("SELECT * FROM content_page ORDER BY array_position(ARRAY['shipping','returns','privacy','terms'], slug::text)")
                .query((rs, n) -> new PageView(rs.getString("slug"), rs.getString("title"), rs.getString("body"),
                        rs.getBoolean("legal_reviewed"), rs.getTimestamp("updated_at").toInstant(), rs.getLong("version"),
                        rs.getString("title_fr"), rs.getString("body_fr")))
                .list();
    }

    @Transactional
    public PageView updatePage(String slug, PageInput in, long actorId) {
        PageView before = pages().stream().filter(p -> p.slug().equals(slug)).findFirst()
                .orElseThrow(() -> ApiException.notFound("Page"));
        Long current = jdbc.sql("SELECT version FROM content_page WHERE slug = :slug FOR UPDATE").param("slug", slug)
                .query(Long.class).single();
        stale(in.version(), current, "page");
        checkText("body", in.body());
        checkText("bodyFr", in.bodyFr());
        String titleFr = blankToNull(in.titleFr());
        String bodyFr = blankToNull(in.bodyFr());
        if ((titleFr == null) != (bodyFr == null)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.", List.of(new FieldErrorDto(
                    titleFr == null ? "titleFr" : "bodyFr", "REQUIRED",
                    "Fill in both the French title and text, or leave both empty.")));
        }
        jdbc.sql("""
                        UPDATE content_page SET title = :title, body = :body, legal_reviewed = :reviewed,
                            title_fr = :titleFr, body_fr = :bodyFr,
                            version = version + 1, updated_at = now() WHERE slug = :slug
                        """)
                .param("title", in.title().trim()).param("body", in.body().trim()).param("reviewed", in.legalReviewed())
                .param("titleFr", titleFr).param("bodyFr", bodyFr)
                .param("slug", slug).update();
        // The audit keeps titles and the review flag; the page text itself can be long.
        audit.record(actorId, new Change("page.update", "content_page", slug, "Changed page " + in.title().trim(),
                Map.of("title", before.title(), "legalReviewed", before.legalReviewed(), "length", before.body().length()),
                Map.of("title", in.title().trim(), "legalReviewed", in.legalReviewed(), "length", in.body().trim().length())));
        evict(CacheNames.PAGE);
        return pages().stream().filter(p -> p.slug().equals(slug)).findFirst().orElseThrow();
    }

    // --- helpers ---------------------------------------------------------------------------------

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    /** Rewrites positions 0..n-1 in the given order; {@code ids} must be every row of the group. */
    private void reorder(String table, String groupColumn, String group, List<Long> ids) {
        List<Long> all = jdbc.sql("SELECT id FROM " + table + " WHERE " + groupColumn + " = :g ORDER BY id FOR UPDATE")
                .param("g", group).query(Long.class).list();
        if (all.size() != ids.size() || !all.containsAll(ids)) {
            throw new ApiException(ErrorCode.STALE_VERSION, "The list changed since you opened it. Reload and try again.");
        }
        for (int i = 0; i < ids.size(); i++) {
            jdbc.sql("UPDATE " + table + " SET position = :p, updated_at = now() WHERE id = :id")
                    .param("p", i).param("id", ids.get(i)).update();
        }
    }

    private static void stale(Long sent, long current, String what) {
        if (sent == null || sent != current) {
            throw new ApiException(ErrorCode.STALE_VERSION,
                    "Someone else changed this " + what + " since you opened it. Reload and try again.");
        }
    }

    private static void checkHref(String href) {
        if (href == null || !HREF.matcher(href.trim()).matches()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.", List.of(new FieldErrorDto(
                    "href", "INVALID", "Use a store path like /sale or a full address starting with https://.")));
        }
    }

    /** Plain text only: the storefront shows it as text, but angle brackets almost always mean pasted HTML. */
    private static void checkText(String field, String text) {
        if (text != null && (text.contains("<") || text.contains(">"))) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.", List.of(new FieldErrorDto(
                    field, "INVALID", "Use plain text without < or >.")));
        }
    }

    private void evict(String name) {
        Cache cache = caches.getCache(name);
        if (cache != null) {
            cache.clear();
        }
    }

    @Configuration
    static class Caches {
        @Bean
        static CacheDefinition faqCache() {
            return new CacheDefinition(CacheNames.FAQ, Duration.ofMinutes(10), Faq.class);
        }

        @Bean
        static CacheDefinition footerCache() {
            return new CacheDefinition(CacheNames.FOOTER, Duration.ofMinutes(10), Footer.class);
        }

        @Bean
        static CacheDefinition pageCache() {
            return new CacheDefinition(CacheNames.PAGE, Duration.ofMinutes(10), Page.class);
        }
    }
}
