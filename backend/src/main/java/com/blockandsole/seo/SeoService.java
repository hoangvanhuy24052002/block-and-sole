package com.blockandsole.seo;

import com.blockandsole.catalog.ImageUrls;
import com.blockandsole.notification.MailSettings;
import com.blockandsole.shared.i18n.Lang;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What crawlers and link previews see for a shop address before any JavaScript runs (D115): title, description,
 * canonical address, the English and French alternates, and structured data for products. The language comes from
 * the address ({@code /fr/…}), never from the visitor's browser, so every crawler gets the same answer.
 */
@Service
public class SeoService {

    private static final Pattern SLUG = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");
    private static final Pattern PRODUCT = Pattern.compile("^/products/([^/]+)$");
    private static final Pattern BRAND = Pattern.compile("^/brands/([^/]+)$");
    private static final Pattern STORE = Pattern.compile("^/stores/([^/]+)$");
    private static final Pattern HELP = Pattern.compile("^/help/([^/]+)$");
    private static final Pattern CATEGORY = Pattern.compile("^/([^/]+)(/[^/]+)?$");
    static final int DESCRIPTION_MAX = 160;

    private final JdbcClient jdbc;
    private final ImageUrls images;
    private final MailSettings site;

    public SeoService(JdbcClient jdbc, ImageUrls images, MailSettings site) {
        this.jdbc = jdbc;
        this.images = images;
        this.site = site;
    }

    /**
     * One page's head.
     *
     * @param path         the address without {@code /fr}, starting with {@code /}
     * @param indexable    false for private and unknown pages ({@code noindex})
     * @param alternates   true when the page exists in both languages under the same address
     * @param redirectPath set when the address is an old one: where the item lives now
     * @param product      structured data for a product page
     */
    public record Head(Lang lang, String path, String title, String description, boolean indexable, boolean alternates,
                       String ogType, String image, String redirectPath, Map<String, Object> product) {
    }

    /** Splits {@code /fr/men} into French and {@code /men}. Trailing slashes and empty input are tidied. */
    static Map.Entry<Lang, String> split(String raw) {
        String path = raw == null || raw.isBlank() ? "/" : raw.strip();
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        Lang lang = Lang.EN;
        if (path.equals("/fr") || path.startsWith("/fr/")) {
            lang = Lang.FR;
            path = path.length() == 3 ? "/" : path.substring(3);
        }
        while (path.length() > 1 && path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return Map.entry(lang, path);
    }

    @Transactional(readOnly = true)
    public Head head(String raw) {
        Map.Entry<Lang, String> parts = split(raw);
        Lang l = parts.getKey();
        String path = parts.getValue();

        SeoPages.Text fixed = SeoPages.PUBLIC.get(path);
        if (fixed != null) {
            return page(l, path, fixed.title(l), fixed.description(l));
        }
        if (SeoPages.isPrivate(path)) {
            return new Head(l, path, privateTitle(l, path), description(l, null), false, false, "website", null, null, null);
        }
        String slug;
        if ((slug = group(PRODUCT, path)) != null) {
            String s = slug;
            return product(l, s).orElseGet(() -> moved(l, "PRODUCT", s));
        }
        if ((slug = group(BRAND, path)) != null) {
            String s = slug;
            return brand(l, s).orElseGet(() -> moved(l, "BRAND", s));
        }
        if ((slug = group(STORE, path)) != null) {
            return store(l, slug).orElseGet(() -> notFound(l, path));
        }
        if ((slug = group(HELP, path)) != null) {
            return contentPage(l, slug).orElseGet(() -> notFound(l, path));
        }
        if (CATEGORY.matcher(path).matches()) {
            String categoryPath = path.substring(1);
            return category(l, categoryPath).orElseGet(() -> moved(l, "CATEGORY", categoryPath));
        }
        return notFound(l, path);
    }

    private static String group(Pattern pattern, String path) {
        Matcher m = pattern.matcher(path);
        return m.matches() ? m.group(1) : null;
    }

    /** The current address of an old product, brand or category address, if there is one (D48, D115). */
    @Transactional(readOnly = true)
    public Optional<String> redirect(String raw) {
        Map.Entry<Lang, String> parts = split(raw);
        String path = parts.getValue();
        Matcher m;
        if ((m = PRODUCT.matcher(path)).matches()) {
            return currentPath("PRODUCT", m.group(1));
        }
        if ((m = BRAND.matcher(path)).matches()) {
            return currentPath("BRAND", m.group(1));
        }
        if (CATEGORY.matcher(path).matches() && !SeoPages.PUBLIC.containsKey(path) && !SeoPages.isPrivate(path)) {
            return currentPath("CATEGORY", path.substring(1));
        }
        return Optional.empty();
    }

    private Optional<String> currentPath(String kind, String old) {
        if (!old.matches("[a-z0-9/-]{1,300}")) {
            return Optional.empty();
        }
        String sql = switch (kind) {
            case "PRODUCT" -> "SELECT '/products/' || p.slug FROM slug_redirect r JOIN product p ON p.id = r.target_id"
                    + " WHERE r.kind = 'PRODUCT' AND r.old_path = :old AND p.status IN ('ACTIVE', 'COMING_SOON')";
            case "BRAND" -> "SELECT '/brands/' || b.slug FROM slug_redirect r JOIN brand b ON b.id = r.target_id"
                    + " WHERE r.kind = 'BRAND' AND r.old_path = :old AND b.active";
            default -> "SELECT '/' || c.path FROM slug_redirect r JOIN category c ON c.id = r.target_id"
                    + " WHERE r.kind = 'CATEGORY' AND r.old_path = :old AND c.active";
        };
        String asked = switch (kind) {
            case "PRODUCT" -> "/products/" + old;
            case "BRAND" -> "/brands/" + old;
            default -> "/" + old;
        };
        // Renamed and renamed back: the old address is the current one, and leading to itself would never end (I26).
        return jdbc.sql(sql).param("old", old).query(String.class).optional().filter(to -> !to.equals(asked));
    }

    private Head moved(Lang l, String kind, String old) {
        Optional<String> to = currentPath(kind, old);
        if (to.isEmpty()) {
            return notFound(l, null);
        }
        Head target = head(l.path(to.get()));
        return new Head(l, target.path(), target.title(), target.description(), false, false, target.ogType(),
                target.image(), target.path(), null);
    }

    private Head page(Lang l, String path, String title, String description) {
        return new Head(l, path, title, description(l, description), true, true, "website", null, null, null);
    }

    private Head notFound(Lang l, String path) {
        return new Head(l, path, l.t("Page not found", "Page introuvable"), description(l, null), false, false,
                "website", null, null, null);
    }

    private static String privateTitle(Lang l, String path) {
        if (path.startsWith("/account")) {
            return l.t("My account", "Mon compte");
        }
        if (path.startsWith("/checkout")) {
            return l.t("Checkout", "Paiement");
        }
        if (path.equals("/bag")) {
            return l.t("Bag", "Sac");
        }
        if (path.equals("/sign-in") || path.equals("/sign-in/two-step")) {
            return l.t("Sign in", "Connexion");
        }
        return null;
    }

    private Optional<Head> product(Lang l, String slug) {
        if (!SLUG.matcher(slug).matches()) {
            return Optional.empty();
        }
        record Row(long id, String slug, String name, String brand, String description, String seoTitle,
                   String seoDescription, String status) {
        }
        Optional<Row> found = jdbc.sql("""
                        SELECT p.id, p.slug, p.name, b.name AS brand, %s AS description, %s AS seo_title,
                               %s AS seo_description, p.status
                        FROM product p JOIN brand b ON b.id = p.brand_id AND b.active
                        WHERE p.slug = :slug AND p.status IN ('ACTIVE', 'COMING_SOON')
                          AND EXISTS (SELECT 1 FROM colourway_listing cw WHERE cw.product_id = p.id)
                        """.formatted(l.col("p.description"), l.col("p.seo_title"), l.col("p.seo_description")))
                .param("slug", slug)
                .query((rs, n) -> new Row(rs.getLong("id"), rs.getString("slug"), rs.getString("name"),
                        rs.getString("brand"), rs.getString("description"), rs.getString("seo_title"),
                        rs.getString("seo_description"), rs.getString("status")))
                .optional();
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Row p = found.get();
        record Offer(String styleCode, String colour, BigDecimal price, int available, String image, boolean released) {
        }
        List<Offer> offers = jdbc.sql("""
                        SELECT cw.style_code, cw.name, cw.price, cw.available,
                               NOT EXISTS (SELECT 1 FROM product_release r WHERE r.colourway_id = cw.id AND r.state <> 'CANCELLED'
                                           AND (r.state = 'DELAYED' OR r.release_at > now())) AS released,
                               i.storage_provider, i.storage_key, i.url
                        FROM colourway_listing cw
                        LEFT JOIN product_image i ON i.id = cw.primary_image_id AND i.status = 'READY'
                        WHERE cw.product_id = :id
                        ORDER BY cw.position
                        """)
                .param("id", p.id())
                .query((rs, n) -> new Offer(rs.getString("style_code"), rs.getString("name"), rs.getBigDecimal("price"),
                        rs.getInt("available"), rs.getString("storage_key") == null ? null
                                : absolute(images.original(rs.getString("storage_provider"), rs.getString("storage_key"),
                                        rs.getString("url"))), rs.getBoolean("released")))
                .list();
        record Rating(long count, BigDecimal average) {
        }
        Rating rating = jdbc.sql("""
                        SELECT count(*) AS n, round(avg(rating), 1) AS average FROM product_review
                        WHERE product_id = :id AND status = 'PUBLISHED'
                        """)
                .param("id", p.id())
                .query((rs, n) -> new Rating(rs.getLong("n"), rs.getBigDecimal("average"))).single();

        String title = p.seoTitle() != null && !p.seoTitle().isBlank() ? p.seoTitle() : p.brand() + " " + p.name();
        String description = p.seoDescription() != null && !p.seoDescription().isBlank() ? p.seoDescription()
                : p.description();
        String path = "/products/" + p.slug();
        String image = offers.stream().map(Offer::image).filter(java.util.Objects::nonNull).findFirst().orElse(null);
        boolean comingSoon = "COMING_SOON".equals(p.status());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("@context", "https://schema.org");
        data.put("@type", "Product");
        data.put("name", p.brand() + " " + p.name());
        data.put("brand", Map.of("@type", "Brand", "name", p.brand()));
        if (p.description() != null && !p.description().isBlank()) {
            data.put("description", clip(p.description(), 5000));
        }
        List<String> pictures = offers.stream().map(Offer::image).filter(java.util.Objects::nonNull).distinct().toList();
        if (!pictures.isEmpty()) {
            data.put("image", pictures);
        }
        if (!offers.isEmpty()) {
            data.put("sku", offers.get(0).styleCode());
        }
        String url = site.link(l, path);
        List<Map<String, Object>> offerData = new ArrayList<>();
        for (Offer o : offers) {
            Map<String, Object> offer = new LinkedHashMap<>();
            offer.put("@type", "Offer");
            offer.put("sku", o.styleCode());
            offer.put("name", o.colour());
            offer.put("price", o.price().setScale(2, java.math.RoundingMode.HALF_UP).toPlainString());
            offer.put("priceCurrency", "CAD");
            offer.put("availability", comingSoon || !o.released() ? "https://schema.org/PreOrder"
                    : o.available() > 0 ? "https://schema.org/InStock" : "https://schema.org/OutOfStock");
            offer.put("itemCondition", "https://schema.org/NewCondition");
            offer.put("url", url + "?style=" + o.styleCode());
            offerData.add(offer);
        }
        if (!offerData.isEmpty()) {
            data.put("offers", offerData);
        }
        if (rating.count() > 0) {
            data.put("aggregateRating", Map.of("@type", "AggregateRating",
                    "ratingValue", rating.average().toPlainString(), "reviewCount", rating.count()));
        }
        return Optional.of(new Head(l, path, title, description(l, description), true, true, "product", image, null,
                data));
    }

    private Optional<Head> brand(Lang l, String slug) {
        if (!SLUG.matcher(slug).matches()) {
            return Optional.empty();
        }
        return jdbc.sql("SELECT slug, name, description FROM brand WHERE slug = :slug AND active")
                .param("slug", slug)
                .query((rs, n) -> {
                    String name = rs.getString("name");
                    // Brand descriptions are English only for now (D117).
                    String about = l.fr() ? null : rs.getString("description");
                    return page(l, "/brands/" + rs.getString("slug"), name, about != null ? about
                            : l.t("Shop " + name + " sneakers and shoes at Block & Sole.",
                                    "Magasinez les chaussures " + name + " chez Block & Sole."));
                })
                .optional();
    }

    private Optional<Head> category(Lang l, String categoryPath) {
        if (!categoryPath.matches("[a-z0-9-]+(/[a-z0-9-]+)?")) {
            return Optional.empty();
        }
        return jdbc.sql("""
                        SELECT c.path, %s AS name, %s AS description, %s AS parent_name
                        FROM category c LEFT JOIN category parent ON parent.id = c.parent_id
                        WHERE c.path = :path AND c.active AND (parent.id IS NULL OR parent.active)
                        """.formatted(l.col("c.name"), l.col("c.description"), l.col("parent.name")))
                .param("path", categoryPath)
                .query((rs, n) -> {
                    String name = rs.getString("name");
                    String title = com.blockandsole.catalog.ProductListService.categoryTitle(l, rs.getString("path"),
                            rs.getString("parent_name"), name);
                    String about = rs.getString("description");
                    return page(l, "/" + rs.getString("path"), title, about != null ? about
                            : l.t("Shop " + title + " at Block & Sole: sneakers and footwear for Canada.",
                                    "Magasinez " + title + " chez Block & Sole : chaussures pour le Canada."));
                })
                .optional();
    }

    private Optional<Head> store(Lang l, String slug) {
        if (!SLUG.matcher(slug).matches()) {
            return Optional.empty();
        }
        return jdbc.sql("""
                        SELECT slug, name, city, province, address_line1 FROM location
                        WHERE slug = :slug AND active AND listed AND type = 'STORE'
                        """)
                .param("slug", slug)
                .query((rs, n) -> page(l, "/stores/" + rs.getString("slug"), rs.getString("name"),
                        l.t("Block & Sole " + rs.getString("name") + ", " + rs.getString("address_line1") + ", "
                                        + rs.getString("city") + ", " + rs.getString("province") + ": hours and pickup.",
                                "Block & Sole " + rs.getString("name") + ", " + rs.getString("address_line1") + ", "
                                        + rs.getString("city") + " (" + rs.getString("province")
                                        + ") : heures d’ouverture et ramassage.")))
                .optional();
    }

    private Optional<Head> contentPage(Lang l, String slug) {
        if (!SLUG.matcher(slug).matches()) {
            return Optional.empty();
        }
        // French only when both French fields are filled in, as on the page (D117).
        return jdbc.sql("SELECT slug, title, body, title_fr, body_fr FROM content_page WHERE slug = :slug")
                .param("slug", slug)
                .query((rs, n) -> {
                    boolean french = l.fr() && notBlank(rs.getString("title_fr")) && notBlank(rs.getString("body_fr"));
                    return page(l, "/help/" + rs.getString("slug"), rs.getString(french ? "title_fr" : "title"),
                            plain(rs.getString(french ? "body_fr" : "body")));
                })
                .optional();
    }

    /** Every indexable address, without the language prefix, for the sitemap. */
    @Transactional(readOnly = true)
    public List<String> indexablePaths() {
        List<String> paths = new ArrayList<>(SeoPages.PUBLIC.keySet());
        paths.addAll(jdbc.sql("""
                        SELECT '/' || c.path FROM category c LEFT JOIN category parent ON parent.id = c.parent_id
                        WHERE c.active AND (parent.id IS NULL OR parent.active) ORDER BY c.path
                        """).query(String.class).list());
        paths.addAll(jdbc.sql("SELECT '/brands/' || slug FROM brand WHERE active ORDER BY slug").query(String.class).list());
        paths.addAll(jdbc.sql("""
                        SELECT '/products/' || p.slug FROM product p JOIN brand b ON b.id = p.brand_id AND b.active
                        WHERE p.status IN ('ACTIVE', 'COMING_SOON')
                          AND EXISTS (SELECT 1 FROM colourway_listing cw WHERE cw.product_id = p.id)
                        ORDER BY p.slug
                        """).query(String.class).list());
        paths.addAll(jdbc.sql("""
                        SELECT '/stores/' || slug FROM location WHERE active AND listed AND type = 'STORE' AND slug IS NOT NULL
                        ORDER BY slug
                        """).query(String.class).list());
        paths.addAll(jdbc.sql("SELECT '/help/' || slug FROM content_page ORDER BY slug").query(String.class).list());
        return paths;
    }

    /** The full storefront address of a path in a language. */
    public String url(Lang l, String path) {
        return site.link(l, path);
    }

    private String absolute(String url) {
        return url != null && url.startsWith("/") ? site.link(url) : url;
    }

    private static String description(Lang l, String text) {
        String plain = plain(text);
        if (plain == null || plain.isBlank()) {
            return l.t(SeoPages.SITE_DESCRIPTION_EN, SeoPages.SITE_DESCRIPTION_FR);
        }
        return clip(plain, DESCRIPTION_MAX);
    }

    /** Markdown-ish text as one plain line. */
    static String plain(String text) {
        if (text == null) {
            return null;
        }
        return text.replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1")
                .replaceAll("(?m)^\\s*(#{1,6}|>|[-*+]|\\d+\\.)\\s+", "")
                .replaceAll("\\*\\*|__|`", "")
                .replaceAll("\\s+", " ")
                .strip();
    }

    static String clip(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        int cut = text.lastIndexOf(' ', max - 1);
        return text.substring(0, cut > max / 2 ? cut : max - 1).strip() + "…";
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
