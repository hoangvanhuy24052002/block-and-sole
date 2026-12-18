package com.blockandsole.rewards;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.rewards.RewardsApi.AdjustInput;
import com.blockandsole.rewards.RewardsApi.HistoryPage;
import com.blockandsole.rewards.RewardsApi.RewardsView;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** A customer's rewards for staff with {@code customer.manage}: summary, history and manual adjustments. */
@RestController
@RequestMapping("/api/v1/admin/customers/{id}/rewards")
@PreAuthorize("hasAuthority('customer.manage')")
@Tag(name = "Admin: customers and staff")
class RewardsAdminController {

    private final RewardsViews views;

    RewardsAdminController(RewardsViews views) {
        this.views = views;
    }

    @GetMapping
    ResponseEntity<RewardsView> get(@PathVariable long id, @RequestParam(defaultValue = "10") int pageSize) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(views.forStaff(id, Math.min(RewardsController.MAX_PAGE_SIZE, Math.max(1, pageSize))));
    }

    @GetMapping("/history")
    ResponseEntity<HistoryPage> history(@PathVariable long id, @RequestParam(defaultValue = "1") int page,
                                        @RequestParam(defaultValue = "10") int pageSize) {
        views.forStaff(id, 1);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(views.history(id, Math.max(1, page), Math.min(RewardsController.MAX_PAGE_SIZE, Math.max(1, pageSize))));
    }

    @PostMapping("/adjustments")
    RewardsView adjust(@PathVariable long id, @Valid @RequestBody AdjustInput body) {
        return views.adjust(id, body.points(), body.reason().trim(), CurrentUser.id());
    }
}
