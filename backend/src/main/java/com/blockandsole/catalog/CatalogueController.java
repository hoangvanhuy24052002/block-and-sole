package com.blockandsole.catalog;

import com.blockandsole.catalog.CatalogueViews.BrandDirectory;
import com.blockandsole.catalog.CatalogueViews.Navigation;
import com.blockandsole.catalog.CatalogueViews.ProductAvailability;
import com.blockandsole.catalog.CatalogueViews.ProductDetail;
import com.blockandsole.catalog.CatalogueViews.ProductPage;
import com.blockandsole.catalog.CatalogueViews.SizeChart;
import com.blockandsole.shared.error.ApiException;
import java.time.Duration;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Public catalogue endpoints. Read-only; admin edits arrive in Phase 7. */
@RestController
@RequestMapping("/api/v1")
class CatalogueController {

    private static final Pattern SLUG = Pattern.compile("^[a-z0-9]+(-[a-z0-9]+)*$");

    private final NavigationService navigation;
    private final ProductListService lists;
    private final ProductDetailService details;

    CatalogueController(NavigationService navigation, ProductListService lists, ProductDetailService details) {
        this.navigation = navigation;
        this.lists = lists;
        this.details = details;
    }

    @GetMapping("/navigation")
    Navigation navigation() {
        return navigation.navigation();
    }

    @GetMapping("/brands")
    BrandDirectory brands() {
        return navigation.brands();
    }

    @GetMapping("/size-chart")
    ResponseEntity<SizeChart> sizeChart() {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePublic())
                .body(navigation.sizeChart());
    }

    /** Filters, sort and page come from the query string; see {@link ProductFilter}. */
    @GetMapping("/products")
    ProductPage products(@RequestParam MultiValueMap<String, String> params) {
        return lists.list(ProductFilter.from(params));
    }

    @GetMapping("/products/{slug}")
    ProductDetail product(@PathVariable String slug) {
        return details.get(checkSlug(slug));
    }

    /** Live stock per size. Kept apart from the cached product so it is never stale. */
    @GetMapping("/products/{slug}/availability")
    ResponseEntity<ProductAvailability> availability(@PathVariable String slug) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(details.availability(checkSlug(slug)));
    }

    private static String checkSlug(String slug) {
        if (slug.length() > 160 || !SLUG.matcher(slug).matches()) {
            throw ApiException.notFound("Product");
        }
        return slug;
    }
}
