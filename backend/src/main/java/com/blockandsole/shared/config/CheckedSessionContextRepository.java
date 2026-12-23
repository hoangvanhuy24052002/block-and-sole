package com.blockandsole.shared.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.DeferredSecurityContext;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

/**
 * The sign-in kept in the HTTP session, checked against the account when it is first used in a request. A sign-in
 * that was ended counts as signed out, even if Redis could not delete its session then (D147). Public pages that
 * never ask who is signed in cost nothing extra.
 */
class CheckedSessionContextRepository extends HttpSessionSecurityContextRepository {

    private final SignInCheck check;

    CheckedSessionContextRepository(SignInCheck check) {
        this.check = check;
    }

    @Override
    public DeferredSecurityContext loadDeferredContext(HttpServletRequest request) {
        DeferredSecurityContext stored = super.loadDeferredContext(request);
        return new DeferredSecurityContext() {
            private SecurityContext context;

            @Override
            public SecurityContext get() {
                if (context == null) {
                    context = checked(request, stored.get());
                }
                return context;
            }

            @Override
            public boolean isGenerated() {
                return stored.isGenerated();
            }
        };
    }

    private SecurityContext checked(HttpServletRequest request, SecurityContext context) {
        Authentication authentication = context.getAuthentication();
        HttpSession session = authentication == null ? null : request.getSession(false);
        if (session == null || check.stillValid(authentication, session)) {
            return context;
        }
        session.invalidate();
        return SecurityContextHolder.createEmptyContext();
    }
}
