package com.blockandsole.release;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.release.ReleaseApi.AlertList;
import com.blockandsole.release.ReleaseApi.CalendarPage;
import com.blockandsole.release.ReleaseApi.ProductReleaseView;
import com.blockandsole.shared.ratelimit.RateLimiter;
import com.blockandsole.shared.ratelimit.RateLimiter.Limit;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.Duration;
import java.util.OptionalLong;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The release calendar, a product's release panel, and the signed-in customer's "Notify me" reminders. */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Releases")
class ReleaseController {

    /** Setting and removing reminders, per account. */
    static final Limit ALERTS = new Limit("release-alerts", 60, Duration.ofHours(1));
    /** Entering, changing and withdrawing draw entries, per account (spec section 20). */
    static final Limit DRAWS = new Limit("release-draw", 20, Duration.ofHours(1));

    private final ReleaseStorefrontService storefront;
    private final ReleaseAlertService alerts;
    private final RateLimiter limiter;
    private final DrawService draws;

    ReleaseController(ReleaseStorefrontService storefront, ReleaseAlertService alerts, RateLimiter limiter,
                      DrawService draws) {
        this.draws = draws;
        this.storefront = storefront;
        this.alerts = alerts;
        this.limiter = limiter;
    }

    @GetMapping("/releases")
    ResponseEntity<CalendarPage> calendar(@RequestParam(defaultValue = "upcoming") String view,
                                          @RequestParam(defaultValue = "1") int page,
                                          @RequestParam(defaultValue = "24") int pageSize) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(storefront.calendar(view, page, pageSize));
    }

    /** Personal (Elite window, purchase limit, reminders) when signed in, so never cached. */
    @GetMapping("/products/{slug}/release")
    ResponseEntity<ProductReleaseView> product(@PathVariable String slug) {
        OptionalLong user = CurrentUser.optionalId();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(storefront.forProduct(slug, user.isPresent() ? user.getAsLong() : null));
    }

    @GetMapping("/account/reminders")
    @PreAuthorize("hasAuthority('wishlist.manage')")
    ResponseEntity<AlertList> list() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(alerts.list(CurrentUser.id()));
    }

    @PutMapping("/account/reminders/releases/{styleCode}")
    @PreAuthorize("hasAuthority('wishlist.manage')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remindRelease(@PathVariable String styleCode) {
        limit();
        alerts.remindRelease(CurrentUser.id(), styleCode);
    }

    @DeleteMapping("/account/reminders/releases/{styleCode}")
    @PreAuthorize("hasAuthority('wishlist.manage')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void forgetRelease(@PathVariable String styleCode) {
        limit();
        alerts.forgetRelease(CurrentUser.id(), styleCode);
    }

    @PutMapping("/account/reminders/restock/{sku}")
    @PreAuthorize("hasAuthority('wishlist.manage')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remindRestock(@PathVariable String sku) {
        limit();
        alerts.remindRestock(CurrentUser.id(), sku);
    }

    @DeleteMapping("/account/reminders/restock/{sku}")
    @PreAuthorize("hasAuthority('wishlist.manage')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void forgetRestock(@PathVariable String sku) {
        limit();
        alerts.forgetRestock(CurrentUser.id(), sku);
    }

    @DeleteMapping("/account/reminders/{id}")
    @PreAuthorize("hasAuthority('wishlist.manage')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void forget(@PathVariable long id) {
        alerts.forget(CurrentUser.id(), id);
    }

    /** Enters a draw with a size, or changes the size (verified members, while entries are open). */
    @PutMapping("/releases/{styleCode}/entry")
    @PreAuthorize("hasAuthority('wishlist.manage')")
    DrawService.MyEntry enter(@PathVariable String styleCode, @Valid @RequestBody ReleaseApi.EnterDraw body) {
        limiter.acquire(DRAWS, "user:" + CurrentUser.id(), "Too many draw changes. Try again later.");
        return draws.enter(CurrentUser.id(), styleCode, body.sku().trim());
    }

    @DeleteMapping("/releases/{styleCode}/entry")
    @PreAuthorize("hasAuthority('wishlist.manage')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void withdraw(@PathVariable String styleCode) {
        limiter.acquire(DRAWS, "user:" + CurrentUser.id(), "Too many draw changes. Try again later.");
        draws.withdraw(CurrentUser.id(), styleCode);
    }

    private void limit() {
        limiter.acquire(ALERTS, "user:" + CurrentUser.id(), "Too many changes to your reminders. Try again later.");
    }
}
