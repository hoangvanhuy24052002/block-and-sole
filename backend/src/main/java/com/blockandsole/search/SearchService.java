package com.blockandsole.search;

import com.blockandsole.catalog.CatalogueViews.ProductCard;
import com.blockandsole.catalog.CatalogueViews.ProductPage;
import com.blockandsole.catalog.CatalogueViews.SearchHints;
import com.blockandsole.catalog.ProductFilter;
import com.blockandsole.catalog.ProductListService;
import com.blockandsole.shared.config.CacheDefinition;
import com.blockandsole.shared.config.CacheNames;
import com.blockandsole.shared.i18n.Lang;
import com.blockandsole.shared.ratelimit.RateLimiter;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.LinkedMultiValueMap;

/**
 * Smart search on PostgreSQL: full-text search (English stemming) over name, brand, SKU, category,
 * colour, tags and description, plus pg_trgm for typos. Exact matches rank first, then similar styles.
 */
@Service
public class SearchService {

    private static final Logger log = LoggerFactory.getLogger(SearchService.class);
    static final int MIN_QUERY = 2;
    /** A search is shown as "popular" only after this many searches, so one-off junk never appears. */
    static final int MIN_COUNT_TO_SHOW = 3;

    private final JdbcClient jdbc;
    private final ProductListService lists;
    private final RateLimiter limiter;
    /** One visitor counts once a day per search, so nobody can push words into "popular searches" alone. */
    private static final RateLimiter.Limit COUNTED = new RateLimiter.Limit("search-counted", 1, Duration.ofDays(1));

    public SearchService(JdbcClient jdbc, ProductListService lists, RateLimiter limiter) {
        this.jdbc = jdbc;
        this.lists = lists;
        this.limiter = limiter;
    }

    public record Suggestions(String query, List<ProductCard> products, List<Link> brands, List<Link> categories,
                              List<String> searches) {
    }

    public record Link(String label, String href) {
    }

    public record Popular(List<String> searches) {
    }

    /** Results page: the product list, plus hints when nothing matched. Records the search for "popular". */
    public ProductPage search(ProductFilter filter, String visitor) {
        ProductPage page = lists.list(filter);
        if (filter.query() == null) {
            return page;
        }
        if (filter.page() == 1 && filter.query().length() >= MIN_QUERY
                && limiter.tryAcquire(COUNTED, visitor + ":" + filter.query())) {
            record(filter.query(), page.total());
        }
        SearchHints hints = new SearchHints(filter.query(), page.total() == 0 ? didYouMean(filter.query()) : null,
                page.total() == 0 ? popular().searches() : new ArrayList<>());
        return new ProductPage(page.items(), page.total(), page.page(), page.pageSize(), page.facets(), page.heading(),
                hints);
    }

    @Cacheable(cacheNames = CacheNames.SEARCH_SUGGEST, key = "#query + ':' + T(com.blockandsole.shared.i18n.Lang).ofRequest().code()")
    @Transactional(readOnly = true)
    public Suggestions suggest(String query) {
        LinkedMultiValueMap<String, String> params = new LinkedMultiValueMap<>();
        params.add("q", query);
        params.add("pageSize", "6");
        List<ProductCard> products = lists.cards(ProductFilter.from(params));
        List<Link> brands = jdbc.sql("""
                        SELECT b.name, b.slug FROM brand b
                        WHERE b.active AND (lower(b.name) LIKE :prefix OR word_similarity(:q, lower(b.name)) >= 0.5)
                          AND EXISTS (SELECT 1 FROM product p WHERE p.brand_id = b.id AND p.status IN ('ACTIVE', 'COMING_SOON'))
                        ORDER BY (lower(b.name) LIKE :prefix) DESC, word_similarity(:q, lower(b.name)) DESC, b.name
                        LIMIT 3
                        """)
                .param("q", query).param("prefix", escapeLike(query) + "%")
                .query((rs, n) -> new Link(rs.getString("name"), "/brands/" + rs.getString("slug")))
                .list();
        // Categories match their English or French name and show the page's language (D110).
        Lang l = Lang.ofRequest();
        List<Link> categories = jdbc.sql("""
                        SELECT c.path, %1$s AS name, %2$s AS parent_name FROM category c
                        LEFT JOIN category parent ON parent.id = c.parent_id
                        WHERE c.active AND (lower(c.name) LIKE :prefix OR word_similarity(:q, lower(c.name)) >= 0.5
                                            OR lower(c.name_fr) LIKE :prefix OR word_similarity(:q, lower(c.name_fr)) >= 0.5)
                          AND EXISTS (SELECT 1 FROM category d
                                      JOIN product_category pc ON pc.category_id = d.id
                                      JOIN product p ON p.id = pc.product_id AND p.status IN ('ACTIVE', 'COMING_SOON')
                                      JOIN colourway_listing cw ON cw.product_id = p.id
                                      WHERE d.active AND (d.path = c.path OR d.path LIKE c.path || '/%%'))
                        ORDER BY (lower(%1$s) LIKE :prefix) DESC, word_similarity(:q, lower(%1$s)) DESC,
                                 parent.position NULLS FIRST, c.position
                        LIMIT 4
                        """.formatted(l.col("c.name"), l.col("parent.name")))
                .param("q", query).param("prefix", escapeLike(query) + "%")
                .query((rs, n) -> new Link(rs.getString("parent_name") == null ? rs.getString("name")
                        : rs.getString("parent_name") + " › " + rs.getString("name"), "/" + rs.getString("path")))
                .list();
        List<String> searches = jdbc.sql("""
                        SELECT query FROM search_query_stat
                        WHERE query LIKE :prefix AND query <> :q AND last_result_count > 0 AND search_count >= :min
                        ORDER BY search_count DESC LIMIT 4
                        """)
                .param("q", query).param("prefix", escapeLike(query) + "%").param("min", MIN_COUNT_TO_SHOW)
                .query(String.class).list();
        return new Suggestions(query, products, brands, categories, searches);
    }

    @Cacheable(CacheNames.POPULAR_SEARCHES)
    @Transactional(readOnly = true)
    public Popular popular() {
        return new Popular(jdbc.sql("""
                        SELECT query FROM search_query_stat WHERE last_result_count > 0 AND search_count >= :min
                        ORDER BY search_count DESC, last_searched_at DESC LIMIT 8
                        """).param("min", MIN_COUNT_TO_SHOW).query(String.class).list());
    }

    /** The closest product, brand or category name, for "Did you mean ...?". */
    String didYouMean(String query) {
        return jdbc.sql("""
                        SELECT term FROM (
                            SELECT lower(p.name) AS term, similarity(lower(p.name), :q) AS s FROM product p
                            WHERE p.status IN ('ACTIVE', 'COMING_SOON')
                            UNION ALL
                            SELECT lower(b.name), similarity(lower(b.name), :q) FROM brand b WHERE b.active
                            UNION ALL
                            SELECT lower(c.name), similarity(lower(c.name), :q) FROM category c WHERE c.active
                            UNION ALL
                            SELECT lower(c.name_fr), similarity(lower(c.name_fr), :q) FROM category c
                            WHERE c.active AND c.name_fr IS NOT NULL
                        ) t
                        WHERE s >= 0.2 AND term <> :q
                        ORDER BY s DESC, term LIMIT 1
                        """)
                .param("q", query).query(String.class).optional().orElse(null);
    }

    /** Counts a search. Failures are logged and never break the results page. */
    private void record(String query, long results) {
        try {
            jdbc.sql("""
                    INSERT INTO search_query_stat (query, search_count, last_result_count, last_searched_at)
                    VALUES (:q, 1, :n, now())
                    ON CONFLICT (query) DO UPDATE SET search_count = search_query_stat.search_count + 1,
                        last_result_count = EXCLUDED.last_result_count, last_searched_at = now()
                    """).param("q", query).param("n", (int) Math.min(results, Integer.MAX_VALUE)).update();
        } catch (RuntimeException e) {
            log.warn("Could not record search statistics: {}", com.blockandsole.shared.error.LogSafe.of(e));
        }
    }

    static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    @Configuration
    static class Caches {
        @Bean
        static CacheDefinition searchSuggestCache() {
            return new CacheDefinition(CacheNames.SEARCH_SUGGEST, Duration.ofMinutes(2), Suggestions.class);
        }

        @Bean
        static CacheDefinition popularSearchesCache() {
            return new CacheDefinition(CacheNames.POPULAR_SEARCHES, Duration.ofMinutes(5), Popular.class);
        }
    }
}
