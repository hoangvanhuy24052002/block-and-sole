package com.blockandsole.search;

import com.blockandsole.catalog.CatalogueViews.ProductPage;
import com.blockandsole.catalog.ProductFilter;
import com.blockandsole.search.SearchService.Popular;
import com.blockandsole.search.SearchService.Suggestions;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/search")
class SearchController {

    private final SearchService search;

    SearchController(SearchService search) {
        this.search = search;
    }

    /** Search results with every product-list filter. {@code q} is required. */
    @GetMapping
    ProductPage search(@RequestParam MultiValueMap<String, String> params, jakarta.servlet.http.HttpServletRequest request) {
        ProductFilter filter = ProductFilter.from(params);
        if (filter.query() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Enter something to search for.");
        }
        return search.search(filter, request.getRemoteAddr());
    }

    /** Autocomplete as you type: products, brands, categories and matching popular searches. */
    @GetMapping("/suggest")
    Suggestions suggest(@RequestParam(name = "q", required = false) String q) {
        String query = ProductFilter.normaliseQuery(q);
        if (query == null || query.length() < SearchService.MIN_QUERY) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Type at least 2 characters.");
        }
        return search.suggest(query);
    }

    @GetMapping("/popular")
    Popular popular() {
        return search.popular();
    }
}
