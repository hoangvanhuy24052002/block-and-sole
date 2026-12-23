package com.blockandsole.catalog;

import com.blockandsole.catalog.CatalogueViews.Crumb;
import com.blockandsole.catalog.CatalogueViews.FacetValue;
import com.blockandsole.catalog.CatalogueViews.Facets;
import com.blockandsole.catalog.CatalogueViews.ListHeading;
import com.blockandsole.catalog.CatalogueViews.ProductCard;
import com.blockandsole.catalog.CatalogueViews.ProductPage;
import com.blockandsole.catalog.CatalogueViews.SizeFacet;
import com.blockandsole.catalog.ProductListSql.Facet;
import com.blockandsole.shared.config.CacheNames;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.i18n.Lang;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Product lists with filter counts, used by category, brand, collection and search pages. */
@Service
public class ProductListService {

    static final Map<String, String> GENDER_LABELS = Map.of("MEN", "Men", "WOMEN", "Women", "UNISEX", "Unisex",
            "KIDS", "Kids");
    static final Map<String, String> GENDER_LABELS_FR = Map.of("MEN", "Hommes", "WOMEN", "Femmes", "UNISEX", "Unisexe",
            "KIDS", "Enfants");
    /** French size system names (D110), same keys as SIZE_SYSTEM_LABELS. */
    static final Map<String, String> SIZE_SYSTEM_LABELS_FR = Map.of(
            "US_M", "Pointure hommes (US)",
            "US_W", "Pointure femmes (US)",
            "US_Y", "Pointure grands enfants",
            "US_C", "Pointure petits enfants et tout-petits",
            "CLOTHING", "Taille de vêtement",
            "CLOTHING_YOUTH", "Taille de vêtement enfant",
            "SOCK", "Pointure de chaussettes");
    static final Map<String, String> SIZE_SYSTEM_LABELS = new LinkedHashMap<>();

    static {
        SIZE_SYSTEM_LABELS.put("US_M", "Men's shoe size (US)");
        SIZE_SYSTEM_LABELS.put("US_W", "Women's shoe size (US)");
        SIZE_SYSTEM_LABELS.put("US_Y", "Big kids' shoe size");
        SIZE_SYSTEM_LABELS.put("US_C", "Little kids' and toddler shoe size");
        SIZE_SYSTEM_LABELS.put("CLOTHING", "Clothing size");
        SIZE_SYSTEM_LABELS.put("CLOTHING_YOUTH", "Kids' clothing size");
        SIZE_SYSTEM_LABELS.put("SOCK", "Sock size");
    }

    /** Price bands as [min, max): the URL value, the English label, min, max and the French label. */
    static final List<String[]> PRICE_BANDS = List.of(
            new String[] {"-50", "Under $50", "0", "50", "Moins de 50 $"},
            new String[] {"50-100", "$50 to $100", "50", "100", "50 $ à 100 $"},
            new String[] {"100-150", "$100 to $150", "100", "150", "100 $ à 150 $"},
            new String[] {"150-200", "$150 to $200", "150", "200", "150 $ à 200 $"},
            new String[] {"200-", "$200 and up", "200", "1000000", "200 $ et plus"});

    /** English title and intro, then French (D110). */
    private static final Map<String, String[]> COLLECTION_HEADINGS = Map.of(
            "new", new String[] {"New arrivals", "The latest pairs and pieces, added in the last 60 days.",
                    "Nouveautés", "Les dernières paires et pièces, ajoutées depuis 60 jours."},
            "sale", new String[] {"Sale", "Marked-down styles while sizes last.",
                    "Soldes", "Des styles à prix réduit, jusqu’à épuisement des pointures."},
            "under-100", new String[] {"Under $100", "Everyday favourites for less than $100.",
                    "Moins de 100 $", "Des favoris de tous les jours à moins de 100 $."},
            "coming-soon", new String[] {"Releases", "Upcoming drops and limited releases.",
                    "Lancements", "Les sorties à venir et les éditions limitées."});

    private final JdbcClient jdbc;
    private final ImageUrls images;

    /**
     * A category page's heading, also its title for crawlers (D115): "Men's Running" / "Course pour hommes", or the
     * plain name where the department does not read as a person (kids, sneakers, clothing, accessories).
     */
    public static String categoryTitle(Lang l, String path, String parentName, String name) {
        if (parentName == null || path.startsWith("kids/") || path.startsWith("sneakers/")
                || path.startsWith("clothing/") || path.startsWith("accessories/")) {
            return name;
        }
        return l.t(parentName + "'s " + name, name + " pour " + parentName.toLowerCase(l.locale()));
    }

    public ProductListService(JdbcClient jdbc, ImageUrls images) {
        this.jdbc = jdbc;
        this.images = images;
    }

    @Cacheable(cacheNames = CacheNames.PRODUCT_LIST,
            key = "#filter.cacheKey() + ':' + T(com.blockandsole.shared.i18n.Lang).ofRequest().code()")
    @Transactional(readOnly = true)
    public ProductPage list(ProductFilter filter) {
        ListHeading heading = heading(filter);
        return new ProductPage(cards(filter), count(filter), filter.page(), filter.pageSize(), facets(filter), heading,
                null);
    }

    /** Cards only, no counts: rails on the homepage and "related products". Not cached on its own. */
    @Transactional(readOnly = true)
    public List<ProductCard> cards(ProductFilter filter) {
        ProductListSql sql = ProductListSql.build(filter, Facet.NONE);
        String rank = filter.query() != null ? ProductListSql.RANK : "0";
        String query = """
                WITH m AS (
                    SELECT p.id AS product_id, cw.id AS colourway_id, cw.position, cw.price, cw.discount_percent,
                           %s AS rank
                    %s WHERE %s
                ), d AS (
                    SELECT DISTINCT ON (product_id) * FROM m ORDER BY product_id, position
                )
                SELECT p.slug, p.name, b.name AS brand_name, p.status, p.release_at, d.rank,
                       cw.name AS colourway_name, cw.style_code, cw.price, cw.regular_price, cw.discount_percent,
                       cw.currency, cw.available,
                       (SELECT count(*) FROM colourway_listing c2 WHERE c2.product_id = p.id) AS colour_count,
                       (SELECT r.release_at FROM product_release r WHERE r.colourway_id = cw.id
                          AND r.state <> 'CANCELLED' AND (r.state = 'DELAYED' OR r.release_at > now())) AS colour_release_at,
                       %s, %s
                FROM d
                JOIN product p ON p.id = d.product_id
                JOIN brand b ON b.id = p.brand_id
                JOIN colourway_listing cw ON cw.id = d.colourway_id
                JOIN product_image i ON i.id = cw.primary_image_id
                LEFT JOIN LATERAL (
                    SELECT * FROM product_image h0
                    WHERE h0.colourway_id = cw.id AND NOT h0.is_primary AND h0.deleted_at IS NULL AND h0.status = 'READY'
                    ORDER BY h0.position, h0.id LIMIT 1) h ON TRUE
                ORDER BY %s
                LIMIT :limit OFFSET :offset
                """.formatted(rank, ProductListSql.FROM, sql.where, ImageUrls.columns("i", "img"),
                ImageUrls.columns("h", "hover"), filter.sort().orderBy());
        return jdbc.sql(query)
                .params(sql.params)
                .param("limit", filter.pageSize())
                .param("offset", (filter.page() - 1L) * filter.pageSize())
                .query((rs, n) -> card(rs))
                .list();
    }

    long count(ProductFilter filter) {
        ProductListSql sql = ProductListSql.build(filter, Facet.NONE);
        return jdbc.sql("SELECT count(DISTINCT p.id) " + ProductListSql.FROM + " WHERE " + sql.where)
                .params(sql.params).query(Long.class).single();
    }

    private ProductCard card(ResultSet rs) throws SQLException {
        String status = rs.getString("status");
        Instant releaseAt = rs.getTimestamp("release_at") == null ? null : rs.getTimestamp("release_at").toInstant();
        // A colourway with an upcoming release shows its own date (D81).
        Instant colourRelease = rs.getTimestamp("colour_release_at") == null ? null
                : rs.getTimestamp("colour_release_at").toInstant();
        boolean isNew = "ACTIVE".equals(status) && releaseAt != null
                && releaseAt.isAfter(Instant.now().minusSeconds(60L * 86400));
        return new ProductCard(rs.getString("slug"), rs.getString("name"), rs.getString("brand_name"),
                rs.getString("colourway_name"), rs.getString("style_code"), rs.getInt("colour_count"),
                rs.getBigDecimal("price"), rs.getBigDecimal("regular_price"), rs.getInt("discount_percent"),
                rs.getString("currency"), rs.getInt("available") == 0, "COMING_SOON".equals(status) || colourRelease != null, isNew,
                colourRelease != null ? colourRelease : releaseAt,
                images.read(rs, "img"), images.read(rs, "hover"));
    }

    // ------------------------------------------------------------------------------- facets
    private Facets facets(ProductFilter f) {
        return new Facets(categoryFacet(f), simple(f, Facet.BRAND, "b.slug", "b.name", "b.name"),
                labelled(simple(f, Facet.GENDER, "p.gender", "p.gender", "p.gender"),
                        Lang.ofRequest().fr() ? GENDER_LABELS_FR : GENDER_LABELS),
                sizeFacet(f), widthFacet(f), simple(f, Facet.COLOUR, "cw.filter_colour", "cw.filter_colour", "cw.filter_colour"),
                simple(f, Facet.MATERIAL, "p.material", "p.material", "p.material"),
                simple(f, Facet.ACTIVITY, "p.activity", "p.activity", "p.activity"),
                priceFacet(f), flag(f, Facet.SALE, "cw.sale_price IS NOT NULL"), flag(f, Facet.AVAILABLE, "cw.available > 0"));
    }

    private List<FacetValue> simple(ProductFilter f, Facet facet, String value, String label, String order) {
        ProductListSql sql = ProductListSql.build(f, facet);
        return jdbc.sql("SELECT " + value + " AS v, " + label + " AS l, count(DISTINCT p.id) AS n "
                        + ProductListSql.FROM + " WHERE " + sql.where + " AND " + value + " IS NOT NULL"
                        + " GROUP BY " + value + ", " + label + " ORDER BY " + order)
                .params(sql.params)
                .query((rs, n) -> new FacetValue(rs.getString("v"), rs.getString("l"), rs.getLong("n")))
                .list();
    }

    private static List<FacetValue> labelled(List<FacetValue> values, Map<String, String> labels) {
        return values.stream().map(v -> new FacetValue(v.value(), labels.getOrDefault(v.value(), v.label()), v.count()))
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
    }

    private long flag(ProductFilter f, Facet facet, String condition) {
        ProductListSql sql = ProductListSql.build(f, facet);
        return jdbc.sql("SELECT count(DISTINCT p.id) " + ProductListSql.FROM + " WHERE " + sql.where + " AND " + condition)
                .params(sql.params).query(Long.class).single();
    }

    private List<FacetValue> categoryFacet(ProductFilter f) {
        ProductListSql sql = ProductListSql.build(f, Facet.CATEGORY);
        String parent = f.category() == null ? "ch.parent_id IS NULL"
                : "ch.parent_id = (SELECT id FROM category WHERE path = :facetParent)";
        var spec = jdbc.sql("""
                        SELECT ch.path AS v, %s AS l, count(DISTINCT p.id) AS n
                        FROM category ch
                        JOIN category c2 ON c2.active AND (c2.path = ch.path OR c2.path LIKE ch.path || '/%%')
                        JOIN product_category pc2 ON pc2.category_id = c2.id
                        JOIN product p ON p.id = pc2.product_id
                        JOIN brand b ON b.id = p.brand_id AND b.active
                        JOIN colourway_listing cw ON cw.product_id = p.id
                        WHERE ch.active AND %s AND %s
                        GROUP BY ch.path, ch.name, ch.name_fr, ch.position
                        ORDER BY ch.position
                        """.formatted(Lang.ofRequest().col("ch.name"), parent, sql.where))
                .params(sql.params);
        if (f.category() != null) {
            spec = spec.param("facetParent", f.category());
        }
        return spec.query((rs, n) -> new FacetValue(rs.getString("v"), rs.getString("l"), rs.getLong("n"))).list();
    }

    private List<SizeFacet> sizeFacet(ProductFilter f) {
        ProductListSql sql = ProductListSql.build(f, Facet.SIZE);
        Map<String, List<FacetValue>> bySystem = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT v.size_system AS sys, v.size_label AS v, min(v.size_sort) AS sort, count(DISTINCT p.id) AS n
                        %s JOIN product_variant v ON v.colourway_id = cw.id AND v.active
                        WHERE %s AND v.size_system <> 'ONE_SIZE'
                        GROUP BY v.size_system, v.size_label
                        ORDER BY v.size_system, sort
                        """.formatted(ProductListSql.FROM, sql.where))
                .params(sql.params)
                .query((rs, n) -> {
                    bySystem.computeIfAbsent(rs.getString("sys"), k -> new ArrayList<>())
                            .add(new FacetValue(rs.getString("sys") + ":" + rs.getString("v"), rs.getString("v"),
                                    rs.getLong("n")));
                    return null;
                })
                .list();
        List<SizeFacet> out = new ArrayList<>();
        boolean french = Lang.ofRequest().fr();
        SIZE_SYSTEM_LABELS.forEach((system, english) -> {
            String label = french ? SIZE_SYSTEM_LABELS_FR.getOrDefault(system, english) : english;
            List<FacetValue> values = bySystem.get(system);
            if (values != null) {
                out.add(new SizeFacet(system, label, values));
            }
        });
        return out;
    }

    private List<FacetValue> widthFacet(ProductFilter f) {
        ProductListSql sql = ProductListSql.build(f, Facet.WIDTH);
        List<FacetValue> values = jdbc.sql("""
                        SELECT v.width AS v, count(DISTINCT p.id) AS n
                        %s JOIN product_variant v ON v.colourway_id = cw.id AND v.active
                        WHERE %s
                        GROUP BY v.width
                        ORDER BY array_position(ARRAY['NARROW', 'STANDARD', 'WIDE', 'EXTRA_WIDE']::varchar[], v.width)
                        """.formatted(ProductListSql.FROM, sql.where))
                .params(sql.params)
                .query((rs, n) -> new FacetValue(rs.getString("v"), widthLabel(rs.getString("v")), rs.getLong("n")))
                .list();
        // A width filter is only useful when there is a choice.
        return values.size() > 1 ? values : new ArrayList<>();
    }

    static String widthLabel(String width) {
        Lang l = Lang.ofRequest();
        return switch (width) {
            case "NARROW" -> l.t("Narrow", "Étroite");
            case "WIDE" -> l.t("Wide", "Large");
            case "EXTRA_WIDE" -> l.t("Extra wide", "Très large");
            default -> "Standard";
        };
    }

    private List<FacetValue> priceFacet(ProductFilter f) {
        ProductListSql sql = ProductListSql.build(f, Facet.PRICE);
        StringBuilder select = new StringBuilder("SELECT ");
        for (int i = 0; i < PRICE_BANDS.size(); i++) {
            String[] band = PRICE_BANDS.get(i);
            select.append(i == 0 ? "" : ", ").append("count(DISTINCT p.id) FILTER (WHERE cw.price >= ").append(band[2])
                    .append(" AND cw.price < ").append(band[3]).append(") AS b").append(i);
        }
        Map<String, Object> row = jdbc.sql(select + ProductListSql.FROM + " WHERE " + sql.where)
                .params(sql.params).query().singleRow();
        List<FacetValue> out = new ArrayList<>();
        for (int i = 0; i < PRICE_BANDS.size(); i++) {
            long n = ((Number) row.get("b" + i)).longValue();
            if (n > 0) {
                String[] band = PRICE_BANDS.get(i);
                out.add(new FacetValue(band[0], Lang.ofRequest().fr() ? band[4] : band[1], n));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------------------ heading
    private ListHeading heading(ProductFilter f) {
        Lang l = Lang.ofRequest();
        List<Crumb> crumbs = new ArrayList<>();
        crumbs.add(new Crumb(l.t("Home", "Accueil"), "/"));
        if (f.category() != null) {
            List<Map<String, Object>> chain = jdbc.sql("""
                            WITH RECURSIVE up AS (
                                SELECT id, parent_id, path, %1$s AS name, %2$s AS description, 0 AS depth FROM category
                                WHERE path = :path AND active
                                UNION ALL
                                SELECT c.id, c.parent_id, c.path, %3$s, %4$s, up.depth + 1
                                FROM category c JOIN up ON c.id = up.parent_id)
                            SELECT path, name, description FROM up ORDER BY depth DESC
                            """.formatted(l.col("name"), l.col("description"), l.col("c.name"), l.col("c.description")))
                    .param("path", f.category()).query().listOfRows();
            if (chain.isEmpty()) {
                throw ApiException.notFound("Category");
            }
            chain.forEach(c -> crumbs.add(new Crumb((String) c.get("name"), "/" + c.get("path"))));
            Map<String, Object> leaf = chain.getLast();
            String title = categoryTitle(l, f.category(),
                    chain.size() > 1 ? (String) chain.get(chain.size() - 2).get("name") : null, (String) leaf.get("name"));
            return new ListHeading(title, (String) leaf.get("description"), crumbs);
        }
        if (f.collection() != null) {
            String[] h = COLLECTION_HEADINGS.get(f.collection());
            int at = l.fr() ? 2 : 0;
            crumbs.add(new Crumb(h[at], null));
            return new ListHeading(h[at], h[at + 1], crumbs);
        }
        if (f.brands().size() == 1 && f.query() == null) {
            Map<String, Object> brand = jdbc.sql("SELECT name, description FROM brand WHERE slug = :slug AND active")
                    .param("slug", f.brands().getFirst()).query().listOfRows().stream().findFirst()
                    .orElseThrow(() -> ApiException.notFound("Brand"));
            crumbs.add(new Crumb(l.t("Brands", "Marques"), "/brands"));
            crumbs.add(new Crumb((String) brand.get("name"), null));
            return new ListHeading((String) brand.get("name"), (String) brand.get("description"), crumbs);
        }
        if (f.sale()) {
            String[] h = COLLECTION_HEADINGS.get("sale");
            crumbs.add(new Crumb(l.t(h[0], h[2]), null));
            return new ListHeading(l.t(h[0], h[2]), l.t(h[1], h[3]), crumbs);
        }
        if (f.query() != null) {
            crumbs.add(new Crumb(l.t("Search", "Recherche"), null));
            return new ListHeading(l.t("Results for “" + f.query() + "”", "Résultats pour « " + f.query() + " »"), null, crumbs);
        }
        crumbs.add(new Crumb(l.t("All products", "Tous les produits"), null));
        return new ListHeading(l.t("All products", "Tous les produits"), null, crumbs);
    }
}
