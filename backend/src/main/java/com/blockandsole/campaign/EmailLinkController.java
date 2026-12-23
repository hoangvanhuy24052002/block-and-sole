package com.blockandsole.campaign;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.campaign.MarketingApi.Confirmed;
import com.blockandsole.campaign.MarketingApi.Preferences;
import com.blockandsole.campaign.MarketingApi.PreferencesUpdate;
import com.blockandsole.campaign.MarketingApi.SignUp;
import com.blockandsole.campaign.MarketingApi.Source;
import com.blockandsole.campaign.MarketingApi.Topic;
import com.blockandsole.campaign.MarketingApi.TokenBody;
import com.blockandsole.campaign.MarketingApi.UnsubscribeRequest;
import com.blockandsole.campaign.MarketingApi.UnsubscribeView;
import com.blockandsole.notification.MailSettings;
import com.blockandsole.shared.ratelimit.RateLimiter;
import com.blockandsole.shared.ratelimit.RateLimiter.Limit;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Marketing email for shoppers (D101–D105): footer sign-up, confirmation link, unsubscribe page and one-click
 * unsubscribe, click links, and the account's choices. Keys and tokens travel in request bodies, except in the
 * click and one-click addresses that mail apps call by themselves.
 */
@RestController
@Tag(name = "Marketing email")
class EmailLinkController {

    static final Limit SIGNUP_PER_IP = new Limit("email-signup-ip", 5, Duration.ofHours(1));
    static final Limit SIGNUP_PER_EMAIL = new Limit("email-signup-email", 5, Duration.ofHours(1));
    static final Limit LINKS_PER_IP = new Limit("email-links-ip", 60, Duration.ofMinutes(10));
    static final String TOO_MANY = "Too many sign-ups from here. Try again in an hour.";

    private final SubscriptionService subscriptions;
    private final CampaignSender sender;
    private final RateLimiter limiter;
    private final MailSettings mail;

    EmailLinkController(SubscriptionService subscriptions, CampaignSender sender, RateLimiter limiter, MailSettings mail) {
        this.subscriptions = subscriptions;
        this.sender = sender;
        this.limiter = limiter;
        this.mail = mail;
    }

    /** The footer form. Same answer whether or not the address was known; a confirmation email follows. */
    @PostMapping("/api/v1/email/subscribe")
    ResponseEntity<Void> subscribe(@Valid @RequestBody SignUp body, HttpServletRequest request) {
        limiter.acquire(SIGNUP_PER_IP, request.getRemoteAddr(), TOO_MANY);
        limiter.acquire(SIGNUP_PER_EMAIL, body.email().strip().toLowerCase(Locale.ROOT), TOO_MANY);
        subscriptions.signUp(body.email(), Topic.NEWS, Source.FOOTER);
        return ResponseEntity.status(HttpStatus.ACCEPTED).cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping("/api/v1/email/confirm")
    ResponseEntity<Confirmed> confirm(@Valid @RequestBody TokenBody body, HttpServletRequest request) {
        limiter.acquire(LINKS_PER_IP, request.getRemoteAddr(), "Too many tries. Wait a few minutes.");
        return noStore(subscriptions.confirm(body.token()));
    }

    @PostMapping("/api/v1/email/unsubscribe/lookup")
    ResponseEntity<UnsubscribeView> lookup(@Valid @RequestBody TokenBody body, HttpServletRequest request) {
        limiter.acquire(LINKS_PER_IP, request.getRemoteAddr(), "Too many tries. Wait a few minutes.");
        return noStore(subscriptions.lookup(body.token()));
    }

    @PostMapping("/api/v1/email/unsubscribe")
    ResponseEntity<UnsubscribeView> unsubscribe(@Valid @RequestBody UnsubscribeRequest body, HttpServletRequest request) {
        limiter.acquire(LINKS_PER_IP, request.getRemoteAddr(), "Too many tries. Wait a few minutes.");
        return noStore(subscriptions.unsubscribe(body.key(), body.topic(), body.all()));
    }

    /**
     * One-click unsubscribe from a mail app (RFC 8058): {@code List-Unsubscribe=One-Click} posted to the address in
     * the email's header. Leaves the email's topic (the campaign's, or the one named).
     */
    @PostMapping("/api/v1/email/one-click")
    ResponseEntity<Void> oneClick(@RequestParam String key, @RequestParam(required = false) Topic topic) {
        if (key.length() <= 60) {
            subscriptions.resolve(key).ifPresent(k -> subscriptions.unsubscribe(key, topic, false));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).build();
    }

    /** A campaign link: counts the click and sends the browser to the store page saved with the campaign (D105). */
    @GetMapping("/api/v1/email/c/{key}/{linkId}")
    ResponseEntity<Void> click(@PathVariable String key, @PathVariable long linkId) {
        // A link saved before addresses were checked (I46) leads to the homepage instead of an error page.
        String path = (key.length() <= 60 ? sender.click(key, linkId) : java.util.Optional.<String>empty())
                .filter(CampaignContent::isStorePath).orElse("/");
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(mail.link(path)))
                .cacheControl(CacheControl.noStore()).header("Referrer-Policy", "no-referrer").build();
    }

    // --- the account's choices ------------------------------------------------------------------------

    @GetMapping("/api/v1/account/marketing")
    @PreAuthorize("hasAuthority('account.manage')")
    ResponseEntity<Preferences> preferences() {
        return noStore(subscriptions.preferences(CurrentUser.id()));
    }

    @PutMapping("/api/v1/account/marketing")
    @PreAuthorize("hasAuthority('account.manage')")
    ResponseEntity<Preferences> update(@Valid @RequestBody PreferencesUpdate body) {
        return noStore(subscriptions.update(CurrentUser.id(), body.topics()));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
