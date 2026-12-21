package com.blockandsole.store;

import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.store.StoreApi.StoreDetail;
import com.blockandsole.store.StoreApi.StoreSearch;
import com.blockandsole.store.StoreApi.StoreStock;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The public store locator. Open hours change through the day, so answers are cached for a minute only. */
@RestController
@RequestMapping("/api/v1/stores")
@Tag(name = "Stores")
class StoreController {

    private final StoreService stores;

    StoreController(StoreService stores) {
        this.stores = stores;
    }

    @GetMapping
    ResponseEntity<StoreSearch> search(@RequestParam(required = false) String q) {
        if (q != null && q.length() > 80) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Search with at most 80 characters.");
        }
        return shortCache(stores.search(q));
    }

    @GetMapping("/{slug}")
    ResponseEntity<StoreDetail> get(@PathVariable String slug) {
        return shortCache(stores.detail(slug));
    }

    @GetMapping("/{slug}/stock")
    ResponseEntity<StoreStock> stock(@PathVariable String slug, @RequestParam String product) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(stores.stock(slug, product));
    }

    private static <T> ResponseEntity<T> shortCache(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(1)).cachePublic()).body(body);
    }
}
