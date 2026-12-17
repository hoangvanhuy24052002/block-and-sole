package com.blockandsole.giftcard;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.giftcard.GiftCardAdminApi.Detail;
import com.blockandsole.giftcard.GiftCardAdminApi.IssueInput;
import com.blockandsole.giftcard.GiftCardAdminApi.Page;
import com.blockandsole.giftcard.GiftCardAdminApi.ReasonInput;
import com.blockandsole.giftcard.GiftCardAdminApi.ReissueInput;
import com.blockandsole.giftcard.GiftCardAdminApi.Row;
import com.blockandsole.giftcard.GiftCardAdminApi.Summary;
import com.blockandsole.giftcard.GiftCardAdminApi.VersionInput;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Gift cards for staff with {@code pricing.manage}. */
@RestController
@RequestMapping("/api/v1/admin/gift-cards")
@PreAuthorize("hasAuthority('pricing.manage')")
@Tag(name = "Admin: gift cards")
class GiftCardAdminController {

    private final GiftCardAdminService service;

    GiftCardAdminController(GiftCardAdminService service) {
        this.service = service;
    }

    @GetMapping
    ResponseEntity<Page<Row>> list(@RequestParam(required = false) String q, @RequestParam(required = false) String status,
                                   @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "25") int pageSize) {
        return noStore(service.list(q, status, page, pageSize));
    }

    @GetMapping("/summary")
    ResponseEntity<Summary> summary() {
        return noStore(service.summary());
    }

    @GetMapping("/{id}")
    ResponseEntity<Detail> detail(@PathVariable long id) {
        return noStore(service.detail(id));
    }

    @PostMapping
    ResponseEntity<Detail> issue(@Valid @RequestBody IssueInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(service.issue(body, CurrentUser.id()));
    }

    @PostMapping("/{id}/disable")
    Detail disable(@PathVariable long id, @Valid @RequestBody ReasonInput body) {
        return service.disable(id, body, CurrentUser.id());
    }

    @PostMapping("/{id}/enable")
    Detail enable(@PathVariable long id, @Valid @RequestBody VersionInput body) {
        return service.enable(id, body.version(), CurrentUser.id());
    }

    @PostMapping("/{id}/reissue")
    ResponseEntity<Detail> reissue(@PathVariable long id, @Valid @RequestBody ReissueInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(service.reissue(id, body, CurrentUser.id()));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
