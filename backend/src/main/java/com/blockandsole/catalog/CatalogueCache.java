package com.blockandsole.catalog;

import com.blockandsole.shared.config.CacheDefinition;
import com.blockandsole.shared.config.CacheNames;
import java.time.Duration;
import com.blockandsole.catalog.CatalogueViews.BrandDirectory;
import com.blockandsole.catalog.CatalogueViews.Navigation;
import com.blockandsole.catalog.CatalogueViews.ProductDetail;
import com.blockandsole.catalog.CatalogueViews.ProductPage;
import com.blockandsole.catalog.CatalogueViews.SizeChart;
import java.util.List;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Catalogue caches and their eviction. Inside a transaction the clear runs after commit
 * (the cache manager is transaction-aware), so readers never cache data that was rolled back.
 */
@Configuration
public class CatalogueCache {

    static final List<String> CATALOGUE_CACHES = List.of(CacheNames.NAVIGATION, CacheNames.BRANDS,
            CacheNames.PRODUCT_LIST, CacheNames.PRODUCT_DETAIL, CacheNames.SEARCH_SUGGEST, CacheNames.HOME);

    private final CacheManager cacheManager;

    public CatalogueCache(CacheManager cacheManager) {
        this.cacheManager = cacheManager;
    }

    /** Call after publishing, unpublishing or editing anything shoppers can see. */
    public void evictAll() {
        for (String name : CATALOGUE_CACHES) {
            Cache cache = cacheManager.getCache(name);
            if (cache != null) {
                cache.clear();
            }
        }
    }

    @Bean
    static CacheDefinition navigationCache() {
        return new CacheDefinition(CacheNames.NAVIGATION, Duration.ofMinutes(10), Navigation.class);
    }

    @Bean
    static CacheDefinition brandsCache() {
        return new CacheDefinition(CacheNames.BRANDS, Duration.ofMinutes(10), BrandDirectory.class);
    }

    @Bean
    static CacheDefinition productListCache() {
        return new CacheDefinition(CacheNames.PRODUCT_LIST, Duration.ofMinutes(2), ProductPage.class);
    }

    @Bean
    static CacheDefinition productDetailCache() {
        return new CacheDefinition(CacheNames.PRODUCT_DETAIL, Duration.ofMinutes(5), ProductDetail.class);
    }

    @Bean
    static CacheDefinition sizeChartCache() {
        return new CacheDefinition(CacheNames.SIZE_CHART, Duration.ofHours(1), SizeChart.class);
    }
}
