package com.blockandsole.auth;

import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** Reads the signed-in user from the security context. */
public final class CurrentUser {

    private CurrentUser() {
    }

    /** The signed-in user's id; throws UNAUTHENTICATED for anonymous requests. */
    public static long id() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AccountPrincipal principal) {
            return principal.id();
        }
        throw new ApiException(ErrorCode.UNAUTHENTICATED, "Sign in to continue.");
    }

    /** The signed-in user's id, or empty for a guest. */
    public static java.util.OptionalLong optionalId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AccountPrincipal principal) {
            return java.util.OptionalLong.of(principal.id());
        }
        return java.util.OptionalLong.empty();
    }

    /** True when the signed-in user's session holds this permission (staff permissions need two-step sign-in). */
    public static boolean has(String permission) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> permission.equals(a.getAuthority()));
    }

    /** Every permission of the signed-in user's session (for the "cannot grant what you do not have" rule). */
    public static java.util.Set<String> permissions() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) {
            return java.util.Set.of();
        }
        return auth.getAuthorities().stream().map(a -> a.getAuthority())
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    /** True when this session passed two-step sign-in. */
    public static boolean mfaVerified() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof AccountPrincipal principal && principal.mfaVerified();
    }
}
