package com.blockandsole.wishlist;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.wishlist.WishlistApi.AddItemRequest;
import com.blockandsole.wishlist.WishlistApi.WishlistView;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in customer's wishlist. */
@RestController
@RequestMapping("/api/v1/wishlist")
@PreAuthorize("hasAuthority('wishlist.manage')")
@Tag(name = "Wishlist")
class WishlistController {

    private final WishlistService wishlist;

    WishlistController(WishlistService wishlist) {
        this.wishlist = wishlist;
    }

    @GetMapping
    ResponseEntity<WishlistView> get() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(wishlist.get(CurrentUser.id()));
    }

    @PostMapping("/items")
    ResponseEntity<WishlistView> add(@Valid @RequestBody AddItemRequest body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(wishlist.add(CurrentUser.id(), body));
    }

    @PostMapping("/items/{id}/move-to-bag")
    ResponseEntity<WishlistView> moveToBag(@PathVariable long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(wishlist.moveToBag(CurrentUser.id(), id));
    }

    @DeleteMapping("/items/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable long id) {
        wishlist.remove(CurrentUser.id(), id);
    }
}
