package com.blockandsole.catalog;

import com.blockandsole.catalog.CatalogueViews.BrandLink;
import com.blockandsole.catalog.CatalogueViews.ColourwayView;
import com.blockandsole.catalog.CatalogueViews.Crumb;
import com.blockandsole.catalog.CatalogueViews.ProductAvailability;
import com.blockandsole.catalog.CatalogueViews.ProductCard;
import com.blockandsole.catalog.CatalogueViews.ProductDetail;
import com.blockandsole.catalog.CatalogueViews.SkuAvailability;
import com.blockandsole.catalog.CatalogueViews.Specs;
import com.blockandsole.catalog.CatalogueViews.VariantView;
import com.blockandsole.shared.config.CacheNames;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.i18n.Lang;
import java.sql.Array;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;

/** Product page data. Three queries for the product, its images and its sizes: no N+1. */
@Service
public class ProductDetailService {

    /** "Only N left" shows at or below this many units, and only when true. */
    public static final int LOW_STOCK_THRESHOLD = 3;

    private final JdbcClient jdbc;
    private final ImageUrls images;
    private final ProductListService lists;

    public ProductDetailService(JdbcClient jdbc, ImageUrls images, ProductListService lists) {
        this.jdbc = jdbc;
        this.images = images;
        this.lists = lists;
    }

    @Cacheable(cacheNames = CacheNames.PRODUCT_DETAIL, key = "#slug + ':' + T(com.blockandsole.shared.i18n.Lang).ofRequest().code()")
    @Transactional(readOnly = true)
    public ProductDetail get(String slug) {
        Lang l = Lang.ofRequest();
        // Brand and product names stay as written (D112); the description, fit note and SEO text have French.
        Row p = jdbc.sql("""
                        SELECT p.id, p.slug, p.name, p.status, p.gender, p.age_group, %s AS description, p.upper_material,
                               p.sole_material, p.closure, p.cushioning, p.activity, p.waterproof, %s AS fit_note, p.tags,
                               p.release_at, %s AS seo_title, %s AS seo_description, b.slug AS brand_slug, b.name AS brand_name,
                               %s AS fell_back
                        FROM product p JOIN brand b ON b.id = p.brand_id AND b.active
                        WHERE p.slug = :slug AND p.status IN ('ACTIVE', 'COMING_SOON')
                          AND EXISTS (SELECT 1 FROM colourway_listing cw WHERE cw.product_id = p.id)
                        """.formatted(l.col("p.description"), l.col("p.fit_note"), l.col("p.seo_title"),
                        l.col("p.seo_description"), l.fellBack("p.description")))
                .param("slug", slug)
                .query((rs, n) -> {
                    Array tags = rs.getArray("tags");
                    Timestamp release = rs.getTimestamp("release_at");
                    return new Row(rs.getLong("id"), new ProductDetail(rs.getLong("id"), rs.getString("slug"),
                            rs.getString("name"), rs.getString("status"),
                            new BrandLink(rs.getString("brand_slug"), rs.getString("brand_name")), rs.getString("gender"),
                            rs.getString("age_group"), rs.getString("description"),
                            new Specs(rs.getString("upper_material"), rs.getString("sole_material"),
                                    rs.getString("closure"), rs.getString("cushioning"), rs.getString("activity"),
                                    rs.getBoolean("waterproof"), rs.getString("fit_note")),
                            tags == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList((String[]) tags.getArray())),
                            release == null ? null : release.toInstant(), "COMING_SOON".equals(rs.getString("status")),
                            null, null, rs.getString("seo_title"), rs.getString("seo_description"), null,
                            Lang.marker(rs.getBoolean("fell_back"))));
                })
                .optional()
                .orElseThrow(() -> ApiException.notFound("Product"));

        long id = p.id();
        Map<Long, List<ImageView>> imagesByColour = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT i.colourway_id, %s
                        FROM product_image i JOIN colourway_listing cw ON cw.id = i.colourway_id
                        WHERE cw.product_id = :id AND i.deleted_at IS NULL AND i.status = 'READY'
                        ORDER BY i.colourway_id, i.is_primary DESC, i.position, i.id
                        """.formatted(ImageUrls.columns("i", "img")))
                .param("id", id)
                .query((rs, n) -> imagesByColour.computeIfAbsent(rs.getLong("colourway_id"), k -> new ArrayList<>())
                        .add(images.read(rs, "img")))
                .list();

        Map<Long, List<VariantView>> variantsByColour = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT v.colourway_id, v.sku, v.size_label, v.size_system, v.width
                        FROM product_variant v JOIN colourway_listing cw ON cw.id = v.colourway_id
                        WHERE cw.product_id = :id AND v.active
                        ORDER BY v.colourway_id,
                                 array_position(ARRAY['NARROW', 'STANDARD', 'WIDE', 'EXTRA_WIDE']::varchar[], v.width),
                                 v.size_sort
                        """)
                .param("id", id)
                .query((rs, n) -> variantsByColour.computeIfAbsent(rs.getLong("colourway_id"), k -> new ArrayList<>())
                        .add(new VariantView(rs.getString("sku"), rs.getString("size_label"), rs.getString("size_system"),
                                rs.getString("width"))))
                .list();

        List<ColourwayView> colourways = jdbc.sql("""
                        SELECT id, style_code, name, filter_colour, price, regular_price, discount_percent, currency
                        FROM colourway_listing WHERE product_id = :id ORDER BY position, id
                        """)
                .param("id", id)
                .query((rs, n) -> new ColourwayView(rs.getString("style_code"), rs.getString("name"),
                        rs.getString("filter_colour"), rs.getBigDecimal("price"), rs.getBigDecimal("regular_price"),
                        rs.getInt("discount_percent"), rs.getString("currency"),
                        imagesByColour.getOrDefault(rs.getLong("id"), new ArrayList<>()),
                        variantsByColour.getOrDefault(rs.getLong("id"), new ArrayList<>())))
                .list();

        String categoryPath = primaryCategory(id, p.detail().gender());
        List<Crumb> crumbs = breadcrumbs(categoryPath, p.detail().name());
        List<ProductCard> related = categoryPath == null ? new ArrayList<>() : related(categoryPath, slug);

        ProductDetail d = p.detail();
        return new ProductDetail(d.id(), d.slug(), d.name(), d.status(), d.brand(), d.gender(), d.ageGroup(),
                d.description(), d.specs(), d.tags(), d.releaseAt(), d.comingSoon(), crumbs, colourways, d.seoTitle(),
                d.seoDescription(), related, d.descriptionLang());
    }

    /** Live stock for every size of the product. Never cached, so "Only 3 left" is always true. */
    @Transactional(readOnly = true)
    public ProductAvailability availability(String slug) {
        List<SkuAvailability> skus = jdbc.sql("""
                        SELECT v.sku, COALESCE(a.available, 0) AS available
                        FROM product p
                        JOIN colourway_listing cw ON cw.product_id = p.id
                        JOIN product_variant v ON v.colourway_id = cw.id AND v.active
                        LEFT JOIN variant_online_availability a ON a.variant_id = v.id
                        WHERE p.slug = :slug AND p.status IN ('ACTIVE', 'COMING_SOON')
                        ORDER BY v.sku
                        """)
                .param("slug", slug)
                .query((rs, n) -> {
                    int available = Math.max(0, rs.getInt("available"));
                    if (available == 0) {
                        return new SkuAvailability(rs.getString("sku"), "SOLD_OUT", 0);
                    }
                    return available <= LOW_STOCK_THRESHOLD
                            ? new SkuAvailability(rs.getString("sku"), "LOW", available)
                            : new SkuAvailability(rs.getString("sku"), "IN_STOCK", null);
                })
                .list();
        if (skus.isEmpty()) {
            throw ApiException.notFound("Product");
        }
        return new ProductAvailability(skus);
    }

    /** The product's category in its own department (a men's shoe sits under Men), deepest first. */
    private String primaryCategory(long productId, String gender) {
        String department = switch (gender) {
            case "WOMEN" -> "women/";
            case "KIDS" -> "kids/";
            default -> "men/";
        };
        return jdbc.sql("""
                        SELECT c.path FROM product_category pc JOIN category c ON c.id = pc.category_id AND c.active
                        WHERE pc.product_id = :id
                        ORDER BY (c.path LIKE :department) DESC, c.position, c.path
                        LIMIT 1
                        """)
                .param("id", productId).param("department", department + "%")
                .query(String.class).optional().orElse(null);
    }

    private List<Crumb> breadcrumbs(String categoryPath, String productName) {
        List<Crumb> crumbs = new ArrayList<>();
        Lang l = Lang.ofRequest();
        crumbs.add(new Crumb(l.t("Home", "Accueil"), "/"));
        if (categoryPath != null) {
            jdbc.sql("""
                            SELECT path, %s AS name FROM category
                            WHERE path = :path OR :path LIKE path || '/%%'
                            ORDER BY length(path)
                            """.formatted(l.col("name")))
                    .param("path", categoryPath)
                    .query((rs, n) -> crumbs.add(new Crumb(rs.getString("name"), "/" + rs.getString("path"))))
                    .list();
        }
        crumbs.add(new Crumb(productName, null));
        return crumbs;
    }

    private List<ProductCard> related(String categoryPath, String slug) {
        LinkedMultiValueMap<String, String> params = new LinkedMultiValueMap<>();
        params.add("category", categoryPath);
        params.add("pageSize", "9");
        return lists.cards(ProductFilter.from(params)).stream()
                .filter(c -> !c.slug().equals(slug))
                .limit(8)
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
    }

    private record Row(long id, ProductDetail detail) {
    }
}
