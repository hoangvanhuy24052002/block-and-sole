package com.blockandsole.giftcard;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.giftcard.GiftCardApi.BalanceRequest;
import com.blockandsole.giftcard.GiftCardApi.BalanceView;
import com.blockandsole.giftcard.GiftCardApi.Options;
import com.blockandsole.giftcard.GiftCardApi.PurchaseRequest;
import com.blockandsole.giftcard.GiftCardApi.PurchaseStart;
import com.blockandsole.giftcard.GiftCardApi.PurchaseView;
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

/** Public e-gift card endpoints: buy one, confirm the payment, check a balance. Never cached. */
@RestController
@RequestMapping("/api/v1/gift-cards")
@Tag(name = "Gift cards")
class GiftCardController {

    static final Limit PURCHASE_PER_IP = new Limit("gift-card-buy-ip", 10, Duration.ofMinutes(10));

    private final GiftCardService cards;
    private final GiftCardPurchaseService purchases;
    private final RateLimiter limiter;

    GiftCardController(GiftCardService cards, GiftCardPurchaseService purchases, RateLimiter limiter) {
        this.cards = cards;
        this.purchases = purchases;
        this.limiter = limiter;
    }

    @GetMapping("/options")
    ResponseEntity<Options> options() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(purchases.options());
    }

    /** {@code Idempotency-Key}: a random value the browser keeps; it also unlocks the confirmation. */
    @PostMapping("/purchases")
    ResponseEntity<PurchaseStart> start(@RequestHeader(name = "Idempotency-Key", required = false) String key,
                                        @Valid @RequestBody PurchaseRequest body, HttpServletRequest request) {
        requireKey(key);
        limiter.acquire(PURCHASE_PER_IP, request.getRemoteAddr(), "Too many attempts. Try again in a few minutes.");
        OptionalLong user = CurrentUser.optionalId();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(purchases.start(key, user.isPresent() ? user.getAsLong() : null, body));
    }

    @PostMapping("/purchases/{number}/confirm")
    ResponseEntity<PurchaseView> confirm(@PathVariable String number,
                                         @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        requireKey(key);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(purchases.confirm(number, key));
    }

    /** Balance check. A POST so the code stays out of URLs and logs. */
    @PostMapping("/balance")
    ResponseEntity<BalanceView> balance(@Valid @RequestBody BalanceRequest body, HttpServletRequest request) {
        limiter.acquire(GiftCardService.LOOKUP_PER_IP, request.getRemoteAddr(), GiftCardService.LOOKUP_LIMITED);
        GiftCardService.Card card = cards.find(body.code()).orElseThrow(() -> GiftCardService.rejected("code", "NOT_FOUND",
                "We can't find that gift card. Check the code in your email."));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new BalanceView(card.last4(), card.balance(), "CAD", card.status()));
    }

    private static void requireKey(String key) {
        if (key == null || !key.matches("^[A-Za-z0-9_-]{16,100}$")) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "An Idempotency-Key header is required.");
        }
    }

}
