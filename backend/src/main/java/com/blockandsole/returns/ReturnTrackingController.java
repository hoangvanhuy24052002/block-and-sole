package com.blockandsole.returns;

import com.blockandsole.order.OrderService;
import com.blockandsole.returns.ReturnApi.GuestLookup;
import com.blockandsole.returns.ReturnApi.GuestReturn;
import com.blockandsole.returns.ReturnApi.Options;
import com.blockandsole.returns.ReturnApi.ReturnView;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.ratelimit.RateLimiter;
import com.blockandsole.shared.ratelimit.RateLimiter.Limit;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Returns for anyone with the order number and its email (guests included), from the Track order page (D41).
 * Shares the tracking limit per network address; a wrong pair always gets the same answer. POST keeps the
 * email out of URLs and logs.
 */
@RestController
@RequestMapping("/api/v1/orders/track")
@Tag(name = "Returns")
class ReturnTrackingController {

    /** The same bucket as order tracking (same name), so lookups here count against it too. */
    static final Limit TRACK_PER_IP = new Limit("track-ip", 10, Duration.ofMinutes(10));

    private final ReturnService returns;
    private final OrderService orders;
    private final RateLimiter limiter;

    ReturnTrackingController(ReturnService returns, OrderService orders, RateLimiter limiter) {
        this.returns = returns;
        this.orders = orders;
        this.limiter = limiter;
    }

    @PostMapping("/return-options")
    ResponseEntity<Options> options(@Valid @RequestBody GuestLookup body, HttpServletRequest request) {
        return ReturnController.noStore(returns.options(find(body.orderNumber(), body.email(), request)));
    }

    @PostMapping("/returns")
    ResponseEntity<ReturnView> create(@Valid @RequestBody GuestReturn body, HttpServletRequest request) {
        ReturnView view = returns.create(find(body.orderNumber(), body.email(), request), body.request());
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(view);
    }

    private long find(String number, String email, HttpServletRequest request) {
        limiter.acquire(TRACK_PER_IP, request.getRemoteAddr(), "Too many tries. Try again in a few minutes.");
        return orders.lookup(number, email).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND,
                "We couldn't find an order with that number and email. Check both and try again."));
    }
}
