package com.blockandsole.order;

import com.blockandsole.order.OrderApi.OrderView;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.ratelimit.RateLimiter;
import com.blockandsole.shared.ratelimit.RateLimiter.Limit;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Order tracking for anyone with the order number and the email it was placed with (guests included).
 * Rate-limited per network address (spec section 20); a wrong pair always gets the same answer.
 * POST so the email never appears in a URL or a log line.
 */
@RestController
@RequestMapping("/api/v1/orders/track")
@Tag(name = "Orders")
class OrderTrackingController {

    static final Limit TRACK_PER_IP = new Limit("track-ip", 10, Duration.ofMinutes(10));

    private final OrderService orders;
    private final InvoiceService invoices;
    private final RateLimiter limiter;

    OrderTrackingController(OrderService orders, InvoiceService invoices, RateLimiter limiter) {
        this.orders = orders;
        this.invoices = invoices;
        this.limiter = limiter;
    }

    record TrackRequest(@NotBlank @Pattern(regexp = "^\\s*[Bb][Ss]-[0-9A-Za-z]{8}\\s*$", message = "Enter an order number like BS-7K2M9QXA.")
                        String orderNumber,
                        @NotBlank @Email @Size(max = 254) String email) {
    }

    @PostMapping
    ResponseEntity<OrderView> track(@Valid @RequestBody TrackRequest body, HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(orders.view(find(body, request)));
    }

    @PostMapping("/cancel")
    ResponseEntity<OrderView> cancel(@Valid @RequestBody TrackRequest body, HttpServletRequest request) {
        long id = find(body, request);
        orders.cancel(id, null);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(orders.view(id));
    }

    @PostMapping(path = "/invoice", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> invoice(@Valid @RequestBody TrackRequest body, HttpServletRequest request) {
        long id = find(body, request);
        return AccountOrderController.pdf(body.orderNumber().trim().toUpperCase(java.util.Locale.ROOT), invoices.invoice(id));
    }

    private long find(TrackRequest body, HttpServletRequest request) {
        limiter.acquire(TRACK_PER_IP, request.getRemoteAddr(), "Too many tries. Try again in a few minutes.");
        return orders.lookup(body.orderNumber(), body.email())
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND,
                        "We couldn't find an order with that number and email. Check both and try again."));
    }
}
