package com.blockandsole.cart;

import com.blockandsole.auth.SignInListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Combines the guest bag into the account's bag at sign-in, then forgets the guest cookie. */
@Component
class CartSignInListener implements SignInListener {

    private static final Logger log = LoggerFactory.getLogger(CartSignInListener.class);
    private final CartService carts;
    private final GuestCartCookie cookie;

    CartSignInListener(CartService carts, GuestCartCookie cookie) {
        this.carts = carts;
        this.cookie = cookie;
    }

    @Override
    public void signedIn(long userId, HttpServletRequest request, HttpServletResponse response) {
        var guest = cookie.read(request);
        if (guest.isEmpty()) {
            return;
        }
        try {
            carts.merge(userId, guest.get());
            cookie.clear(response);
        } catch (RuntimeException e) {
            // Keep the cookie: the guest bag is still there and the next sign-in tries again.
            log.warn("Could not combine the guest bag for account {}: {}", userId, com.blockandsole.shared.error.LogSafe.of(e));
        }
    }
}
