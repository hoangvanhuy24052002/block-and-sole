package com.blockandsole.cart;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.cart.CartApi.AddItemRequest;
import com.blockandsole.cart.CartApi.CartView;
import com.blockandsole.cart.CartApi.CouponRequest;
import com.blockandsole.cart.CartApi.EstimateView;
import com.blockandsole.pricing.PriceCalculator.Delivery;
import com.blockandsole.pricing.PricingService;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import com.blockandsole.cart.CartApi.UpdateItemRequest;
import com.blockandsole.cart.CartService.CartOwner;
import com.blockandsole.shared.ratelimit.RateLimiter;
import com.blockandsole.shared.ratelimit.RateLimiter.Limit;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.time.Duration;
import java.util.OptionalLong;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The bag, for guests (cookie) and signed-in customers alike. Responses are never cached. */
@RestController
@RequestMapping("/api/v1/cart")
@Tag(name = "Cart")
class CartController {

    /** New guest bags per IP: phone companies put many customers behind one, but it still stops filling the table. */
    static final Limit NEW_GUEST_CART_PER_IP = new Limit("guest-cart", 300, Duration.ofHours(1));
    /** Coupon tries per network address: enough for typos, too few to guess codes. */
    static final Limit COUPON_PER_IP = new Limit("coupon-ip", 10, Duration.ofMinutes(10));

    private final CartService carts;
    private final GuestCartCookie cookie;
    private final RateLimiter limiter;

    CartController(CartService carts, GuestCartCookie cookie, RateLimiter limiter) {
        this.carts = carts;
        this.cookie = cookie;
        this.limiter = limiter;
    }

    @GetMapping
    ResponseEntity<CartView> get(HttpServletRequest request, HttpServletResponse response) {
        CartOwner owner = owner(request, response, false);
        if (owner.guestHash() != null) {
            cookie.refresh(request, response);
        }
        return ok(carts.get(owner));
    }

    @PostMapping("/items")
    ResponseEntity<CartView> add(@Valid @RequestBody AddItemRequest body, HttpServletRequest request,
                                 HttpServletResponse response) {
        return ok(carts.add(owner(request, response, true), body));
    }

    @PatchMapping("/items/{id}")
    ResponseEntity<CartView> update(@PathVariable long id, @Valid @RequestBody UpdateItemRequest body,
                                    HttpServletRequest request, HttpServletResponse response) {
        return ok(carts.update(owner(request, response, false), id, body));
    }

    @DeleteMapping("/items/{id}")
    ResponseEntity<CartView> remove(@PathVariable long id, HttpServletRequest request, HttpServletResponse response) {
        return ok(carts.remove(owner(request, response, false), id));
    }

    @PutMapping("/coupon")
    ResponseEntity<CartView> applyCoupon(@Valid @RequestBody CouponRequest body, HttpServletRequest request,
                                         HttpServletResponse response) {
        limiter.acquire(COUPON_PER_IP, request.getRemoteAddr(), "Too many codes tried. Try again in a few minutes.");
        return ok(carts.applyCoupon(owner(request, response, false), body.code()));
    }

    @DeleteMapping("/coupon")
    ResponseEntity<CartView> removeCoupon(HttpServletRequest request, HttpServletResponse response) {
        return ok(carts.removeCoupon(owner(request, response, false)));
    }

    /** Points to spend on the bag (signed-in rewards members). */
    @PutMapping("/reward")
    ResponseEntity<CartView> setReward(@Valid @RequestBody CartApi.RewardRequest body, HttpServletRequest request,
                                       HttpServletResponse response) {
        return ok(carts.setReward(owner(request, response, false), body.points()));
    }

    @DeleteMapping("/reward")
    ResponseEntity<CartView> removeReward(HttpServletRequest request, HttpServletResponse response) {
        CartOwner owner = owner(request, response, false);
        return ok(owner.userId() == null ? carts.get(owner) : carts.setReward(owner, 0));
    }

    /** Delivery and tax for a province (and STANDARD or EXPRESS delivery) before checkout. */
    @GetMapping("/estimate")
    ResponseEntity<EstimateView> estimate(@RequestParam String province,
                                          @RequestParam(defaultValue = "STANDARD") String delivery,
                                          HttpServletRequest request, HttpServletResponse response) {
        if (!PricingService.PROVINCES.contains(province)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choose a Canadian province or territory.");
        }
        Delivery method = switch (delivery) {
            case "STANDARD" -> Delivery.STANDARD;
            case "EXPRESS" -> Delivery.EXPRESS;
            default -> throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choose standard or express delivery.");
        };
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(carts.estimate(owner(request, response, false), province, method));
    }

    @PostMapping("/notice/dismiss")
    ResponseEntity<CartView> dismissNotice(HttpServletRequest request, HttpServletResponse response) {
        return ok(carts.dismissNotice(owner(request, response, false)));
    }

    /** Signed in: the account's bag. Guest: the cookie's bag; a write without one starts a new bag. */
    private CartOwner owner(HttpServletRequest request, HttpServletResponse response, boolean create) {
        OptionalLong userId = CurrentUser.optionalId();
        if (userId.isPresent()) {
            return CartOwner.user(userId.getAsLong());
        }
        // A made-up cookie, or one whose bag was deleted, starts a new bag like no cookie at all: the limit below counts it.
        var existing = cookie.read(request).filter(hash -> !create || carts.guestBagExists(hash));
        if (existing.isPresent()) {
            return CartOwner.guest(existing.get());
        }
        if (!create) {
            return CartOwner.none();
        }
        limiter.acquire(NEW_GUEST_CART_PER_IP, request.getRemoteAddr(),
                "Too many new bags from this network. Try again later.");
        return CartOwner.guest(cookie.issue(response));
    }

    private static ResponseEntity<CartView> ok(CartView view) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(view);
    }
}
