package com.blockandsole.content;

import com.blockandsole.catalog.CatalogueViews.BrandLink;
import com.blockandsole.catalog.CatalogueViews.ProductCard;
import com.blockandsole.catalog.ImageUrls;
import com.blockandsole.catalog.NavigationService;
import com.blockandsole.catalog.ProductFilter;
import com.blockandsole.catalog.ProductListService;
import com.blockandsole.content.HomeContent.CategoryTile;
import com.blockandsole.content.HomeContent.Media;
import com.blockandsole.content.HomeContent.Section;
import com.blockandsole.shared.config.CacheDefinition;
import com.blockandsole.shared.config.CacheNames;
import com.blockandsole.shared.storage.StorageProperties;
import com.blockandsole.shared.storage.StorageService;
import com.blockandsole.shared.i18n.Lang;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;

@Service
public class ContentService {

    static final List<String> TILE_DEPARTMENTS = List.of("men", "women", "kids", "sneakers", "clothing", "accessories");

    private final JdbcClient jdbc;
    private final ProductListService lists;
    private final NavigationService navigation;
    private final ImageUrls images;
    private final StorageService storage;
    private final List<Integer> widths;
    private final java.time.Clock clock;

    public ContentService(JdbcClient jdbc, ProductListService lists, NavigationService navigation, ImageUrls images,
                          StorageService storage, StorageProperties properties, java.time.Clock clock) {
        this.clock = clock;
        this.jdbc = jdbc;
        this.lists = lists;
        this.navigation = navigation;
        this.images = images;
        this.storage = storage;
        this.widths = properties.limits().responsiveWidths();
    }

    @Cacheable(cacheNames = CacheNames.HOME, key = "T(com.blockandsole.shared.i18n.Lang).ofRequest()")
    @Transactional(readOnly = true)
    public HomeContent home() {
        List<Section> sections = sections();
        java.util.Set<String> shown = new java.util.HashSet<>();
        sections.forEach(s -> shown.add(s.type()));
        // Only the product lists that are on the page are loaded.
        List<BrandLink> brands = shown.contains("BRANDS") ? navigation.navigation().featuredBrands() : List.of();
        return new HomeContent(sections,
                shown.contains("NEW_ARRIVALS") ? rail("collection", "new", "sort", "newest") : List.of(),
                shown.contains("TRENDING") ? rail("sort", "recommended") : List.of(),
                shown.contains("UPCOMING") ? rail("collection", "coming-soon", "sort", "newest") : List.of(),
                shown.contains("SALE") ? rail("collection", "sale", "sort", "discount") : List.of(),
                shown.contains("CATEGORIES") ? categoryTiles() : List.of(), brands);
    }

    private List<ProductCard> rail(String... keyValues) {
        LinkedMultiValueMap<String, String> params = new LinkedMultiValueMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            params.add(keyValues[i], keyValues[i + 1]);
        }
        params.add("pageSize", "8");
        return lists.cards(ProductFilter.from(params));
    }

    private List<Section> sections() {
        Lang l = Lang.ofRequest();
        return jdbc.sql("""
                        SELECT s.section_key, s.section_type, %s AS eyebrow, %s AS headline, %s AS vertical_text,
                               %s AS panel_title, %s AS body, %s AS cta_label, s.cta_href, %s AS fell_back,
                               a1.storage_provider AS a1_provider, a1.storage_key AS a1_key, a1.url AS a1_url,
                               a1.width AS a1_width, a1.height AS a1_height, a1.alt_text AS a1_alt,
                               a1.credit AS a1_credit, a1.credit_url AS a1_credit_url,
                               a2.storage_provider AS a2_provider, a2.storage_key AS a2_key, a2.url AS a2_url,
                               a2.width AS a2_width, a2.height AS a2_height, a2.alt_text AS a2_alt,
                               a2.credit AS a2_credit, a2.credit_url AS a2_credit_url
                        FROM content_section s
                        LEFT JOIN media_asset a1 ON a1.id = s.primary_asset_id
                        LEFT JOIN media_asset a2 ON a2.id = s.secondary_asset_id
                        WHERE s.visible AND (s.starts_at IS NULL OR s.starts_at <= :now)
                          AND (s.ends_at IS NULL OR s.ends_at > :now)
                        ORDER BY s.position, s.id
                        """.formatted(l.col("s.eyebrow"), l.col("s.headline"), l.col("s.vertical_text"),
                        l.col("s.panel_title"), l.col("s.body"), l.col("s.cta_label"),
                        l.fellBack("s.headline") + " OR " + l.fellBack("s.body")))
                .param("now", java.sql.Timestamp.from(clock.instant()))
                .query((rs, n) -> new Section(rs.getString("section_key"), rs.getString("section_type"),
                        rs.getString("eyebrow"), rs.getString("headline"), rs.getString("vertical_text"),
                        rs.getString("panel_title"), rs.getString("body"), rs.getString("cta_label"),
                        rs.getString("cta_href"), media(rs, "a1"), media(rs, "a2"),
                        Lang.marker(rs.getBoolean("fell_back"))))
                .list();
    }

    private Media media(ResultSet rs, String p) throws SQLException {
        String key = rs.getString(p + "_key");
        if (key == null) {
            return null;
        }
        int width = rs.getInt(p + "_width");
        boolean sameProvider = storage.provider().name().equals(rs.getString(p + "_provider"));
        String url = sameProvider ? storage.url(key) : rs.getString(p + "_url");
        String srcSet = sameProvider ? storage.srcSet(key, width, widths) : url + " " + width + "w";
        return new Media(url, srcSet, width, rs.getInt(p + "_height"), rs.getString(p + "_alt"),
                rs.getString(p + "_credit"), rs.getString(p + "_credit_url"));
    }

    private List<CategoryTile> categoryTiles() {
        List<CategoryTile> tiles = jdbc.sql("""
                        SELECT DISTINCT ON (dept.path) dept.path, %s AS name,
                               (SELECT count(DISTINCT p2.id) FROM category c2
                                JOIN product_category pc2 ON pc2.category_id = c2.id
                                JOIN product p2 ON p2.id = pc2.product_id AND p2.status IN ('ACTIVE', 'COMING_SOON')
                                WHERE c2.active AND (c2.path = dept.path OR c2.path LIKE dept.path || '/%%')
                                  AND EXISTS (SELECT 1 FROM colourway_listing x2 WHERE x2.product_id = p2.id)) AS n, %s
                        FROM category dept
                        JOIN category c ON c.active AND (c.path = dept.path OR c.path LIKE dept.path || '/%%')
                        JOIN product_category pc ON pc.category_id = c.id
                        JOIN product p ON p.id = pc.product_id AND p.status = 'ACTIVE'
                        JOIN colourway_listing cw ON cw.product_id = p.id AND cw.position = (
                            SELECT min(position) FROM colourway_listing x WHERE x.product_id = p.id)
                        JOIN product_image i ON i.id = cw.primary_image_id
                        WHERE dept.parent_id IS NULL AND dept.active AND dept.path = ANY(:departments)
                        ORDER BY dept.path, p.featured DESC, p.release_at DESC NULLS LAST, p.id
                        """.formatted(Lang.ofRequest().col("dept.name"), ImageUrls.columns("i", "img")))
                .param("departments", TILE_DEPARTMENTS.toArray(String[]::new))
                .query((rs, n) -> new CategoryTile(rs.getString("path"), rs.getString("name"), rs.getLong("n"),
                        images.read(rs, "img")))
                .list();
        List<CategoryTile> ordered = new ArrayList<>();
        for (String dept : TILE_DEPARTMENTS) {
            tiles.stream().filter(t -> t.path().equals(dept)).findFirst().ifPresent(ordered::add);
        }
        return ordered;
    }

    @Configuration
    static class Caches {
        @Bean
        static CacheDefinition homeCache() {
            // Short: scheduled sections start and end on time within a minute.
        return new CacheDefinition(CacheNames.HOME, Duration.ofMinutes(1), HomeContent.class);
        }
    }
}
