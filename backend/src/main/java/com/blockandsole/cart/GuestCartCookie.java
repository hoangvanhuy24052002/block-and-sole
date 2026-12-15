package com.blockandsole.cart;

import com.blockandsole.shared.config.AppProperties;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * The guest bag's cookie: 32 random bytes, HttpOnly, sent only to the API. The database keeps only its
 * SHA-256, so a database leak cannot be used to open someone's bag.
 */
@Component
public class GuestCartCookie {

    static final String NAME = "BSCART";
    private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9_-]{43}");
    private final SecureRandom random = new SecureRandom();
    private final boolean secure;

    GuestCartCookie(AppProperties properties) {
        this.secure = properties.cookies().secure();
    }

    /** The hash of a well-formed cookie in the request, if any. */
    /** The hash of the guest bag cookie, if the request has a valid one. */
    public Optional<String> read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        for (Cookie cookie : cookies) {
            if (NAME.equals(cookie.getName()) && cookie.getValue() != null && FORMAT.matcher(cookie.getValue()).matches()) {
                return Optional.of(hash(cookie.getValue()));
            }
        }
        return Optional.empty();
    }

    /** Creates a new random value, sets the cookie and returns the value's hash. */
    String issue(HttpServletResponse response) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String value = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        write(response, value, CartService.GUEST_CART_LIFETIME.toSeconds());
        return hash(value);
    }

    /** Keeps the cookie alive as long as the bag is used (sliding 30 days). */
    void refresh(HttpServletRequest request, HttpServletResponse response) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return;
        }
        for (Cookie cookie : cookies) {
            if (NAME.equals(cookie.getName()) && cookie.getValue() != null && FORMAT.matcher(cookie.getValue()).matches()) {
                write(response, cookie.getValue(), CartService.GUEST_CART_LIFETIME.toSeconds());
            }
        }
    }

    void clear(HttpServletResponse response) {
        write(response, "", 0);
    }

    private void write(HttpServletResponse response, String value, long maxAgeSeconds) {
        ResponseCookie cookie = ResponseCookie.from(NAME, value)
                .httpOnly(true).secure(secure).sameSite("Lax").path("/api").maxAge(maxAgeSeconds).build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }
}
