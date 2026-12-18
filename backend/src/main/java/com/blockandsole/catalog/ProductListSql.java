package com.blockandsole.catalog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds the WHERE clause for product lists and their filter counts. Only fixed SQL fragments are
 * concatenated; every value is a named parameter. Each filter count leaves out its own filter, so
 * picking one brand still shows how many products the other brands have.
 */
final class ProductListSql {

    /** A filter group that has counts. */
    enum Facet { NONE, CATEGORY, BRAND, GENDER, SIZE, WIDTH, COLOUR, MATERIAL, ACTIVITY, PRICE, SALE, AVAILABLE }

    static final String VISIBLE = "p.status IN ('ACTIVE', 'COMING_SOON')";
    static final String NEW_DAYS = "60";

    /** Products, their brand and the colours shoppers can see. */
    static final String FROM = """
             FROM product p
             JOIN brand b ON b.id = p.brand_id AND b.active
             JOIN colourway_listing cw ON cw.product_id = p.id
            """;

    /** OR of the query's words, so near matches still appear below exact ones. */
    static final String TS_ANY = "replace(plainto_tsquery('english', :q)::text, ' & ', ' | ')::tsquery";
    static final String TS_ALL = "plainto_tsquery('english', :q)";
    static final String RANK = "(ts_rank_cd(p.search_vector, " + TS_ANY + ") "
            + "+ CASE WHEN p.search_vector @@ " + TS_ALL + " THEN 1 ELSE 0 END "
            + "+ word_similarity(:q, p.name) + 0.5 * word_similarity(:q, b.name))";

    final String where;
    final Map<String, Object> params;

    private ProductListSql(String where, Map<String, Object> params) {
        this.where = where;
        this.params = params;
    }

    static ProductListSql build(ProductFilter f, Facet exclude) {
        List<String> and = new ArrayList<>();
        Map<String, Object> params = new HashMap<>();
        and.add(VISIBLE);

        if (f.category() != null) {
            and.add("""
                    EXISTS (SELECT 1 FROM product_category pc JOIN category c ON c.id = pc.category_id
                            WHERE pc.product_id = p.id AND c.active AND (c.path = :category OR c.path LIKE :categoryPrefix))""");
            params.put("category", f.category());
            params.put("categoryPrefix", f.category() + "/%");
        }
        if (!f.slugs().isEmpty()) {
            and.add("p.slug = ANY(:slugs)");
            params.put("slugs", f.slugs().toArray(String[]::new));
        }
        if (!f.brands().isEmpty() && exclude != Facet.BRAND) {
            and.add("b.slug = ANY(:brands)");
            params.put("brands", f.brands().toArray(String[]::new));
        }
        if (!f.genders().isEmpty() && exclude != Facet.GENDER) {
            and.add("p.gender = ANY(:genders)");
            params.put("genders", withUnisex(f.genders()));
        }
        if (!f.colours().isEmpty() && exclude != Facet.COLOUR) {
            and.add("cw.filter_colour = ANY(:colours)");
            params.put("colours", f.colours().toArray(String[]::new));
        }
        if (!f.materials().isEmpty() && exclude != Facet.MATERIAL) {
            and.add("p.material = ANY(:materials)");
            params.put("materials", f.materials().toArray(String[]::new));
        }
        if (!f.activities().isEmpty() && exclude != Facet.ACTIVITY) {
            and.add("p.activity = ANY(:activities)");
            params.put("activities", f.activities().toArray(String[]::new));
        }
        if (exclude != Facet.PRICE) {
            if (f.priceMin() != null) {
                and.add("cw.price >= :priceMin");
                params.put("priceMin", f.priceMin());
            }
            if (f.priceMax() != null) {
                and.add("cw.price < :priceMax");
                params.put("priceMax", f.priceMax());
            }
        }
        if ((f.sale() || "sale".equals(f.collection())) && exclude != Facet.SALE) {
            and.add("cw.sale_price IS NOT NULL");
        }
        if ("under-100".equals(f.collection())) {
            and.add("cw.price < 100");
        }
        if ("new".equals(f.collection())) {
            and.add("p.status = 'ACTIVE' AND p.release_at > now() - INTERVAL '" + NEW_DAYS + " days'");
        }
        if ("coming-soon".equals(f.collection())) {
            // Coming-soon products and colourways with an upcoming release (D81).
            and.add("(p.status = 'COMING_SOON' OR EXISTS (SELECT 1 FROM product_release r WHERE r.colourway_id = cw.id"
                    + " AND r.state <> 'CANCELLED' AND (r.state = 'DELAYED' OR r.release_at > now())))");
        }

        // Size, width and stock are about the same SKU: "size 10 in stock" means that SKU has stock.
        List<String> variant = new ArrayList<>();
        if (!f.sizes().isEmpty() && exclude != Facet.SIZE) {
            variant.add("(v.size_system || ':' || v.size_label) = ANY(:sizes)");
            params.put("sizes", f.sizes().toArray(String[]::new));
        }
        if (!f.widths().isEmpty() && exclude != Facet.WIDTH) {
            variant.add("v.width = ANY(:widths)");
            params.put("widths", f.widths().toArray(String[]::new));
        }
        if (f.available() && exclude != Facet.AVAILABLE) {
            variant.add("COALESCE(a.available, 0) > 0");
        }
        if (!variant.isEmpty()) {
            and.add("""
                    EXISTS (SELECT 1 FROM product_variant v
                            LEFT JOIN variant_online_availability a ON a.variant_id = v.id
                            WHERE v.colourway_id = cw.id AND v.active AND """ + " " + String.join(" AND ", variant) + ")");
        }

        if (f.query() != null) {
            and.add("(p.search_vector @@ " + TS_ANY + " OR word_similarity(:q, p.search_text) >= 0.5 "
                    + "OR similarity(p.name, :q) >= 0.3)");
            params.put("q", f.query());
        }
        return new ProductListSql(String.join("\n   AND ", and), params);
    }

    /** Men's and women's lists include unisex products. */
    private static String[] withUnisex(List<String> genders) {
        Set<String> out = new LinkedHashSet<>(genders);
        if (out.contains("MEN") || out.contains("WOMEN")) {
            out.add("UNISEX");
        }
        return out.toArray(String[]::new);
    }
}
