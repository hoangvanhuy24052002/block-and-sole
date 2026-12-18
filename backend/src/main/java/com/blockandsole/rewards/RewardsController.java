package com.blockandsole.rewards;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.rewards.RewardsApi.HistoryPage;
import com.blockandsole.rewards.RewardsApi.ProgramView;
import com.blockandsole.rewards.RewardsApi.RewardsView;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The program (public) and the signed-in customer's own points ({@code rewards.use}). */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Rewards")
class RewardsController {

    static final int MAX_PAGE_SIZE = 50;

    private final RewardsViews views;

    RewardsController(RewardsViews views) {
        this.views = views;
    }

    @GetMapping("/rewards/program")
    ResponseEntity<ProgramView> program() {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic()).body(views.program());
    }

    @GetMapping("/account/rewards")
    @PreAuthorize("hasAuthority('rewards.use')")
    ResponseEntity<RewardsView> mine(@RequestParam(defaultValue = "20") int pageSize) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(views.rewards(CurrentUser.id(), Math.min(MAX_PAGE_SIZE, Math.max(1, pageSize))));
    }

    @GetMapping("/account/rewards/history")
    @PreAuthorize("hasAuthority('rewards.use')")
    ResponseEntity<HistoryPage> history(@RequestParam(defaultValue = "1") int page,
                                        @RequestParam(defaultValue = "20") int pageSize) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(views.history(CurrentUser.id(), Math.max(1, page), Math.min(MAX_PAGE_SIZE, Math.max(1, pageSize))));
    }
}
