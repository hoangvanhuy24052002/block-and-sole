package com.blockandsole.review;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.review.ReviewApi.MyReview;
import com.blockandsole.review.ReviewApi.PhotoView;
import com.blockandsole.review.ReviewApi.ReportInput;
import com.blockandsole.review.ReviewApi.ReviewInput;
import com.blockandsole.review.ReviewApi.ReviewPage;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.ratelimit.RateLimiter;
import com.blockandsole.shared.ratelimit.RateLimiter.Limit;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Reading reviews is public; writing, voting and reporting need {@code review.write} (customers). */
@RestController
@Tag(name = "Reviews")
class ReviewController {

    static final Limit WRITE_PER_USER = new Limit("review-write", 10, Duration.ofHours(1));
    static final Limit PHOTO_PER_USER = new Limit("review-photo", 20, Duration.ofHours(1));
    static final Limit REPORT_PER_USER = new Limit("review-report", 20, Duration.ofHours(1));

    private final ReviewService reviews;
    private final RateLimiter limiter;

    ReviewController(ReviewService reviews, RateLimiter limiter) {
        this.reviews = reviews;
        this.limiter = limiter;
    }

    @GetMapping("/api/v1/products/{slug}/reviews")
    ResponseEntity<ReviewPage> list(@PathVariable String slug, @RequestParam(required = false) String sort,
                                    @RequestParam(required = false) Integer rating,
                                    @RequestParam(defaultValue = "false") boolean photos,
                                    @RequestParam(defaultValue = "1") int page,
                                    @RequestParam(defaultValue = "10") int pageSize) {
        OptionalLong viewer = CurrentUser.optionalId();
        Long viewerId = viewer.isPresent() ? viewer.getAsLong() : null;
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(reviews.page(slug, sort, rating, photos, page, pageSize, viewerId));
    }

    @PostMapping("/api/v1/products/{slug}/reviews")
    @PreAuthorize("hasAuthority('review.write')")
    ResponseEntity<MyReview> create(@PathVariable String slug, @Valid @RequestBody ReviewInput body) {
        long user = CurrentUser.id();
        limiter.acquire(WRITE_PER_USER, String.valueOf(user), "You've written a lot of reviews in a short time. Try again later.");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reviews.create(slug, user, body));
    }

    @PutMapping("/api/v1/reviews/{id}")
    @PreAuthorize("hasAuthority('review.write')")
    ResponseEntity<MyReview> update(@PathVariable long id, @Valid @RequestBody ReviewInput body) {
        long user = CurrentUser.id();
        limiter.acquire(WRITE_PER_USER, String.valueOf(user), "You've changed a lot of reviews in a short time. Try again later.");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reviews.update(id, user, body));
    }

    @DeleteMapping("/api/v1/reviews/{id}")
    @PreAuthorize("hasAuthority('review.write')")
    ResponseEntity<Void> delete(@PathVariable long id) {
        reviews.delete(id, CurrentUser.id());
        return ResponseEntity.noContent().build();
    }

    @PostMapping(path = "/api/v1/reviews/{id}/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('review.write')")
    ResponseEntity<PhotoView> addPhoto(@PathVariable long id, @RequestPart("file") MultipartFile file) throws IOException {
        long user = CurrentUser.id();
        limiter.acquire(PHOTO_PER_USER, String.valueOf(user), "Too many uploads. Try again later.");
        if (file.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Choose a photo to upload.");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reviews.addPhoto(id, user, file.getBytes()));
    }

    @DeleteMapping("/api/v1/reviews/{id}/photos/{photoId}")
    @PreAuthorize("hasAuthority('review.write')")
    ResponseEntity<Void> deletePhoto(@PathVariable long id, @PathVariable long photoId) {
        reviews.deletePhoto(id, photoId, CurrentUser.id());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/v1/reviews/{id}/helpful")
    @PreAuthorize("hasAuthority('review.write')")
    ResponseEntity<Map<String, Integer>> helpful(@PathVariable long id) {
        return ResponseEntity.ok(Map.of("helpfulCount", reviews.vote(id, CurrentUser.id(), true)));
    }

    @DeleteMapping("/api/v1/reviews/{id}/helpful")
    @PreAuthorize("hasAuthority('review.write')")
    ResponseEntity<Map<String, Integer>> unhelpful(@PathVariable long id) {
        return ResponseEntity.ok(Map.of("helpfulCount", reviews.vote(id, CurrentUser.id(), false)));
    }

    @PostMapping("/api/v1/reviews/{id}/report")
    @PreAuthorize("hasAuthority('review.write')")
    ResponseEntity<Void> report(@PathVariable long id, @Valid @RequestBody ReportInput body) {
        long user = CurrentUser.id();
        limiter.acquire(REPORT_PER_USER, String.valueOf(user), "Too many reports. Try again later.");
        reviews.report(id, user, body);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/v1/account/reviews")
    @PreAuthorize("hasAuthority('review.write')")
    ResponseEntity<List<MyReview>> mine() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reviews.mine(CurrentUser.id()));
    }
}
