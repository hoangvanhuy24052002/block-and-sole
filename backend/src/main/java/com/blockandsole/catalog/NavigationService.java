package com.blockandsole.catalog;

import com.blockandsole.catalog.CatalogueViews.BrandDirectory;
import com.blockandsole.catalog.CatalogueViews.BrandEntry;
import com.blockandsole.catalog.CatalogueViews.BrandLink;
import com.blockandsole.catalog.CatalogueViews.NavDepartment;
import com.blockandsole.catalog.CatalogueViews.NavLink;
import com.blockandsole.catalog.CatalogueViews.Navigation;
import com.blockandsole.catalog.CatalogueViews.SizeChart;
import com.blockandsole.catalog.CatalogueViews.SizeRow;
import com.blockandsole.shared.config.CacheNames;
import com.blockandsole.shared.i18n.Lang;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Mega menu, brand directory and size chart. Empty categories and brands are hidden. */
@Service
public class NavigationService {

    /** A product counts when shoppers can see it: published, with at least one listed colour. */
    private static final String LISTED = """
            p.status IN ('ACTIVE', 'COMING_SOON') AND EXISTS (SELECT 1 FROM colourway_listing cw WHERE cw.product_id = p.id)
            """;

    private final JdbcClient jdbc;
    private final ImageUrls imageUrls;

    public NavigationService(JdbcClient jdbc, ImageUrls imageUrls) {
        this.jdbc = jdbc;
        this.imageUrls = imageUrls;
    }

    @Cacheable(cacheNames = CacheNames.NAVIGATION, key = "T(com.blockandsole.shared.i18n.Lang).ofRequest()")
    @Transactional(readOnly = true)
    public Navigation navigation() {
        Lang l = Lang.ofRequest();
        Map<String, NavDepartment> departments = new LinkedHashMap<>();
        Map<String, Long> departmentCounts = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT c.path, %s AS name, parent.path AS parent_path, count(DISTINCT p.id) AS n
                        FROM category c
                        LEFT JOIN category parent ON parent.id = c.parent_id
                        JOIN category d ON d.active AND (d.path = c.path OR d.path LIKE c.path || '/%%')
                        JOIN product_category pc ON pc.category_id = d.id
                        JOIN product p ON p.id = pc.product_id AND %s
                        WHERE c.active AND (parent.id IS NULL OR parent.active)
                        GROUP BY c.path, c.name, c.name_fr, parent.path, parent.position, c.position
                        ORDER BY COALESCE(parent.position, c.position), parent.path NULLS FIRST, c.position
                        """.formatted(l.col("c.name"), LISTED))
                .query((rs, n) -> {
                    String parent = rs.getString("parent_path");
                    if (parent == null) {
                        departments.put(rs.getString("path"),
                                new NavDepartment(rs.getString("path"), rs.getString("name"), new ArrayList<>()));
                        departmentCounts.put(rs.getString("path"), rs.getLong("n"));
                    } else if (departments.containsKey(parent)) {
                        departments.get(parent).children()
                                .add(new NavLink(rs.getString("path"), rs.getString("name"), rs.getLong("n")));
                    }
                    return null;
                })
                .list();
        List<BrandLink> featured = brands().brands().stream()
                .filter(BrandEntry::featured)
                .map(b -> new BrandLink(b.slug(), b.name()))
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        return new Navigation(new ArrayList<>(departments.values()), featured);
    }

    @Cacheable(CacheNames.BRANDS)
    @Transactional(readOnly = true)
    public BrandDirectory brands() {
        return new BrandDirectory(jdbc.sql("""
                        SELECT b.slug, b.name, b.description, b.featured, b.logo_storage_provider, b.logo_storage_key,
                               b.logo_url, count(p.id) AS n
                        FROM brand b JOIN product p ON p.brand_id = b.id AND %s
                        WHERE b.active
                        GROUP BY b.id
                        ORDER BY lower(b.name)
                        """.formatted(LISTED))
                .query((rs, n) -> new BrandEntry(rs.getString("slug"), rs.getString("name"), rs.getString("description"),
                        rs.getBoolean("featured"), rs.getLong("n"),
                        rs.getString("logo_storage_key") == null ? null : imageUrls.original(
                                rs.getString("logo_storage_provider"), rs.getString("logo_storage_key"), rs.getString("logo_url"))))
                .list());
    }

    @Cacheable(CacheNames.SIZE_CHART)
    @Transactional(readOnly = true)
    public SizeChart sizeChart() {
        return new SizeChart(jdbc.sql("""
                        SELECT size_system, label, us_men, us_women, uk, eu, cm FROM size_chart
                        ORDER BY array_position(ARRAY['US_M', 'US_W', 'US_Y', 'US_C']::varchar[], size_system), sort_order
                        """)
                .query((rs, n) -> new SizeRow(rs.getString("size_system"), rs.getString("label"),
                        rs.getBigDecimal("us_men"), rs.getBigDecimal("us_women"), rs.getString("uk"),
                        rs.getBigDecimal("eu"), rs.getBigDecimal("cm")))
                .list());
    }
}
