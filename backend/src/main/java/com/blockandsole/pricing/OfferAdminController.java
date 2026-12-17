package com.blockandsole.pricing;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.pricing.OfferAdminApi.CouponInput;
import com.blockandsole.pricing.OfferAdminApi.CouponView;
import com.blockandsole.pricing.OfferAdminApi.OfferPage;
import com.blockandsole.pricing.OfferAdminApi.PromotionInput;
import com.blockandsole.pricing.OfferAdminApi.PromotionView;
import com.blockandsole.pricing.OfferAdminApi.TargetOption;
import com.blockandsole.pricing.OfferAdminApi.Version;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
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

/** Coupons and automatic promotions for staff with {@code pricing.manage}. */
@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasAuthority('pricing.manage')")
@Tag(name = "Admin: coupons and promotions")
class OfferAdminController {

    private final OfferAdminService offers;

    OfferAdminController(OfferAdminService offers) {
        this.offers = offers;
    }

    @GetMapping("/coupons")
    ResponseEntity<OfferPage> coupons(@RequestParam(required = false) String q, @RequestParam(required = false) String status,
                                      @RequestParam(defaultValue = "1") int page,
                                      @RequestParam(defaultValue = "25") int pageSize) {
        return noStore(offers.coupons(q, status, page, pageSize));
    }

    @GetMapping("/coupons/{id}")
    ResponseEntity<CouponView> coupon(@PathVariable long id) {
        return noStore(offers.coupon(id));
    }

    @PostMapping("/coupons")
    ResponseEntity<CouponView> createCoupon(@Valid @RequestBody CouponInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(offers.createCoupon(body, CurrentUser.id()));
    }

    @PutMapping("/coupons/{id}")
    CouponView updateCoupon(@PathVariable long id, @Valid @RequestBody CouponInput body) {
        return offers.updateCoupon(id, body, CurrentUser.id());
    }

    @DeleteMapping("/coupons/{id}")
    ResponseEntity<Void> deleteCoupon(@PathVariable long id, @Valid @RequestBody Version body) {
        offers.deleteCoupon(id, body.version(), CurrentUser.id());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/promotions")
    ResponseEntity<OfferPage> promotions(@RequestParam(required = false) String q,
                                         @RequestParam(required = false) String status,
                                         @RequestParam(defaultValue = "1") int page,
                                         @RequestParam(defaultValue = "25") int pageSize) {
        return noStore(offers.promotions(q, status, page, pageSize));
    }

    @GetMapping("/promotions/{id}")
    ResponseEntity<PromotionView> promotion(@PathVariable long id) {
        return noStore(offers.promotion(id));
    }

    @PostMapping("/promotions")
    ResponseEntity<PromotionView> createPromotion(@Valid @RequestBody PromotionInput body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(offers.createPromotion(body, CurrentUser.id()));
    }

    @PutMapping("/promotions/{id}")
    PromotionView updatePromotion(@PathVariable long id, @Valid @RequestBody PromotionInput body) {
        return offers.updatePromotion(id, body, CurrentUser.id());
    }

    @DeleteMapping("/promotions/{id}")
    ResponseEntity<Void> deletePromotion(@PathVariable long id, @Valid @RequestBody Version body) {
        offers.deletePromotion(id, body.version(), CurrentUser.id());
        return ResponseEntity.noContent().build();
    }

    /** Products, brands or categories to limit an offer to, by name. */
    @GetMapping("/offer-targets")
    ResponseEntity<List<TargetOption>> targets(@RequestParam String type, @RequestParam(required = false) String q) {
        return noStore(offers.targetOptions(type, q));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
