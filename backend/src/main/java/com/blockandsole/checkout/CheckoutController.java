package com.blockandsole.checkout;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.cart.CartService.CartOwner;
import com.blockandsole.cart.GuestCartCookie;
import com.blockandsole.checkout.CheckoutApi.CheckoutRequest;
import com.blockandsole.checkout.CheckoutApi.OptionsView;
import com.blockandsole.checkout.CheckoutApi.QuoteRequest;
import com.blockandsole.checkout.CheckoutApi.QuoteView;
import com.blockandsole.checkout.CheckoutApi.StartView;
import com.blockandsole.giftcard.GiftCardService;
import com.blockandsole.order.OrderApi.OrderView;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.ratelimit.RateLimiter;
import com.blockandsole.shared.ratelimit.RateLimiter.Limit;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Duration;
import java.util.OptionalLong;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Checkout for guests and customers alike, using the same bag as {@code /api/v1/cart}. Never cached. */
@RestController
@RequestMapping("/api/v1/checkout")
@Tag(name = "Checkout")
class CheckoutController {

    static final Limit START_PER_IP = new Limit("checkout-ip", 20, Duration.ofMinutes(10));

    private final CheckoutService checkout;
    private final GuestCartCookie cookie;
    private final RateLimiter limiter;

    CheckoutController(CheckoutService checkout, GuestCartCookie cookie, RateLimiter limiter) {
        this.checkout = checkout;
        this.cookie = cookie;
        this.limiter = limiter;
    }

    @GetMapping("/options")
    ResponseEntity<OptionsView> options() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(checkout.options());
    }

    @PostMapping("/quote")
    ResponseEntity<QuoteView> quote(@Valid @RequestBody QuoteRequest body, HttpServletRequest request) {
        countGiftCardLookup(body.giftCardCode(), request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(checkout.quote(owner(request), body));
    }

    /** Places the order and starts payment. {@code Idempotency-Key}: a random value per attempt, 8–100 characters. */
    @PostMapping
    ResponseEntity<StartView> start(@RequestHeader(name = "Idempotency-Key", required = false) String key,
                                    @Valid @RequestBody CheckoutRequest body, HttpServletRequest request) {
        if (key == null || !key.matches("^[A-Za-z0-9_-]{8,100}$")) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "An Idempotency-Key header is required.");
        }
        limiter.acquire(START_PER_IP, request.getRemoteAddr(), "Too many checkout attempts. Try again in a few minutes.");
        countGiftCardLookup(body.giftCardCode(), request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(checkout.start(owner(request), key, body));
    }

    /** After paying: the server checks with the provider and returns the order. */
    @PostMapping("/{orderNumber}/confirm")
    ResponseEntity<OrderView> confirm(@PathVariable String orderNumber, HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(checkout.confirm(owner(request), orderNumber));
    }

    /** After a failed payment: what the browser needs to try again on the same order. */
    @PostMapping("/{orderNumber}/pay")
    ResponseEntity<StartView> payAgain(@PathVariable String orderNumber, HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(checkout.payAgain(owner(request), orderNumber));
    }

    /** A gift card code is a guess at a secret: each lookup counts against the balance-check limit (D71). */
    private void countGiftCardLookup(String code, HttpServletRequest request) {
        if (code != null && !code.isBlank()) {
            limiter.acquire(GiftCardService.LOOKUP_PER_IP, request.getRemoteAddr(), GiftCardService.LOOKUP_LIMITED);
        }
    }

    private CartOwner owner(HttpServletRequest request) {
        OptionalLong userId = CurrentUser.optionalId();
        if (userId.isPresent()) {
            return CartOwner.user(userId.getAsLong());
        }
        return cookie.read(request).map(CartOwner::guest).orElse(CartOwner.none());
    }
}
