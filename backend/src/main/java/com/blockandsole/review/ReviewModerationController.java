package com.blockandsole.review;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.review.ReviewApi.HideInput;
import com.blockandsole.review.ReviewApi.ModerationPage;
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

/** Review moderation for staff with {@code review.moderate}. The admin screen arrives with the admin area (Phase 7). */
@RestController
@RequestMapping("/api/v1/admin/reviews")
@PreAuthorize("hasAuthority('review.moderate')")
@Tag(name = "Admin: reviews")
class ReviewModerationController {

    private final ReviewService reviews;

    ReviewModerationController(ReviewService reviews) {
        this.reviews = reviews;
    }

    /** {@code filter}: reported (default), hidden or all. */
    @GetMapping
    ResponseEntity<ModerationPage> queue(@RequestParam(defaultValue = "reported") String filter,
                                         @RequestParam(defaultValue = "1") int page,
                                         @RequestParam(defaultValue = "20") int pageSize) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reviews.queue(filter, page, pageSize));
    }

    @PostMapping("/{id}/hide")
    ResponseEntity<Void> hide(@PathVariable long id, @Valid @RequestBody HideInput body) {
        reviews.hide(id, CurrentUser.id(), body);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/restore")
    ResponseEntity<Void> restore(@PathVariable long id) {
        reviews.restore(id, CurrentUser.id());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/dismiss-reports")
    ResponseEntity<Void> dismiss(@PathVariable long id) {
        reviews.dismissReports(id, CurrentUser.id());
        return ResponseEntity.noContent().build();
    }
}
