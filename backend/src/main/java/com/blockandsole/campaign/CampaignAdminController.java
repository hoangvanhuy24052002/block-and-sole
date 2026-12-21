package com.blockandsole.campaign;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.campaign.MarketingApi.Audience;
import com.blockandsole.campaign.MarketingApi.AudienceCount;
import com.blockandsole.campaign.MarketingApi.CampaignInput;
import com.blockandsole.campaign.MarketingApi.CampaignPage;
import com.blockandsole.campaign.MarketingApi.CampaignView;
import com.blockandsole.campaign.MarketingApi.Preview;
import com.blockandsole.campaign.MarketingApi.ProductPick;
import com.blockandsole.campaign.MarketingApi.ScheduleRequest;
import com.blockandsole.campaign.MarketingApi.SubscriberDetail;
import com.blockandsole.campaign.MarketingApi.SubscriberPage;
import com.blockandsole.campaign.MarketingApi.Topic;
import com.blockandsole.campaign.MarketingApi.VersionBody;
import com.blockandsole.shared.ratelimit.RateLimiter;
import com.blockandsole.shared.ratelimit.RateLimiter.Limit;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Email campaigns and subscribers for staff with {@code campaign.manage} (D103–D107). */
@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasAuthority('campaign.manage')")
@Tag(name = "Campaigns (staff)")
class CampaignAdminController {

    static final Limit TESTS_PER_STAFF = new Limit("campaign-test", 10, Duration.ofHours(1));

    private final CampaignAdminService campaigns;
    private final RateLimiter limiter;

    CampaignAdminController(CampaignAdminService campaigns, RateLimiter limiter) {
        this.campaigns = campaigns;
        this.limiter = limiter;
    }

    record AudienceQuery(@NotNull Topic topic, @NotNull @Valid Audience audience) {
    }

    record TestSent(String to) {
    }

    @GetMapping("/campaigns")
    ResponseEntity<CampaignPage> list(@RequestParam(required = false) String status) {
        return noStore(campaigns.list(status));
    }

    @PostMapping("/campaigns")
    ResponseEntity<CampaignView> create(@Valid @RequestBody CampaignInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(campaigns.create(body, CurrentUser.id()));
    }

    @GetMapping("/campaigns/{id}")
    ResponseEntity<CampaignView> get(@PathVariable long id) {
        return noStore(campaigns.get(id));
    }

    @PutMapping("/campaigns/{id}")
    ResponseEntity<CampaignView> update(@PathVariable long id, @Valid @RequestBody CampaignInput body) {
        return noStore(campaigns.update(id, body, CurrentUser.id()));
    }

    @DeleteMapping("/campaigns/{id}")
    ResponseEntity<Void> delete(@PathVariable long id, @RequestParam long version) {
        campaigns.delete(id, version, CurrentUser.id());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/campaigns/audience")
    ResponseEntity<AudienceCount> audience(@Valid @RequestBody AudienceQuery body) {
        return noStore(campaigns.count(body.topic(), body.audience()));
    }

    @PostMapping("/campaigns/preview")
    ResponseEntity<Preview> preview(@Valid @RequestBody CampaignInput body) {
        return noStore(campaigns.preview(body));
    }

    @GetMapping("/campaigns/products")
    ResponseEntity<List<ProductPick>> products(@RequestParam(required = false) String q,
                                               @RequestParam(required = false) List<Long> ids) {
        // ids: the colours a saved products block already holds, so the editor can name them (at most 4 a block).
        if (ids != null && !ids.isEmpty()) {
            return noStore(campaigns.picked(ids.stream().limit(30 * 4).toList()));
        }
        return noStore(campaigns.products(q));
    }

    @PostMapping("/campaigns/{id}/test")
    ResponseEntity<TestSent> test(@PathVariable long id) {
        limiter.acquire(TESTS_PER_STAFF, String.valueOf(CurrentUser.id()), "You've sent 10 tests this hour. Try again later.");
        return noStore(new TestSent(campaigns.testSend(id, CurrentUser.id())));
    }

    @PostMapping("/campaigns/{id}/schedule")
    ResponseEntity<CampaignView> schedule(@PathVariable long id, @Valid @RequestBody ScheduleRequest body) {
        return noStore(campaigns.schedule(id, body.at(), body.version(), CurrentUser.id()));
    }

    @PostMapping("/campaigns/{id}/{action:unschedule|pause|resume|cancel}")
    ResponseEntity<CampaignView> move(@PathVariable long id, @PathVariable String action, @Valid @RequestBody VersionBody body) {
        long me = CurrentUser.id();
        return noStore(switch (action) {
            case "unschedule" -> campaigns.unschedule(id, body.version(), me);
            case "pause" -> campaigns.pause(id, body.version(), me);
            case "resume" -> campaigns.resume(id, body.version(), me);
            default -> campaigns.cancel(id, body.version(), me);
        });
    }

    @GetMapping("/subscribers")
    ResponseEntity<SubscriberPage> subscribers(@RequestParam(required = false) String q,
                                               @RequestParam(required = false) Topic topic,
                                               @RequestParam(defaultValue = "1") int page) {
        return noStore(campaigns.subscribers(q, topic, Math.max(page, 1), 25));
    }

    @GetMapping("/subscribers/{id}")
    ResponseEntity<SubscriberDetail> subscriber(@PathVariable long id) {
        return noStore(campaigns.subscriber(id));
    }

    @PostMapping("/subscribers/{id}/remove")
    ResponseEntity<SubscriberDetail> remove(@PathVariable long id) {
        return noStore(campaigns.removeAll(id, CurrentUser.id()));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
