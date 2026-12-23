package com.blockandsole.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfLogoutHandler;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.security.web.authentication.SpringSessionRememberMeServices;
import org.springframework.stereotype.Component;

/**
 * Starts and ends sessions (stored in Redis by Spring Session).
 * <ul>
 *   <li>Sign-in always starts a new session ID (no session fixation) and a new CSRF token.</li>
 *   <li>"Keep me signed in" sets a long idle timeout and a persistent cookie; otherwise the
 *       cookie ends with the browser and the session after {@code app.auth.session-idle}.</li>
 *   <li>A password change ends every other session of that user, found through the principal index.</li>
 * </ul>
 */
@Component
class SessionManager {

    private static final Logger log = LoggerFactory.getLogger(SessionManager.class);

    private final SecurityContextRepository contextRepository;
    private final CsrfAuthenticationStrategy csrfStrategy;
    private final CsrfLogoutHandler csrfLogout;
    private final FindByIndexNameSessionRepository<?> sessions;
    private final AuthProperties properties;
    private final SessionEpochs epochs;
    private final org.springframework.beans.factory.ObjectProvider<SignInListener> listeners;

    SessionManager(SecurityContextRepository contextRepository, CsrfTokenRepository csrfTokenRepository,
                   FindByIndexNameSessionRepository<?> sessions, AuthProperties properties, SessionEpochs epochs,
                   org.springframework.beans.factory.ObjectProvider<SignInListener> listeners) {
        this.contextRepository = contextRepository;
        this.csrfStrategy = new CsrfAuthenticationStrategy(csrfTokenRepository);
        this.csrfLogout = new CsrfLogoutHandler(csrfTokenRepository);
        this.sessions = sessions;
        this.properties = properties;
        this.epochs = epochs;
        this.listeners = listeners;
    }

    private static final String KEEP_SIGNED_IN = "keepSignedIn";

    void signIn(HttpServletRequest request, HttpServletResponse response, AccountPrincipal principal,
                List<GrantedAuthority> authorities, boolean rememberMe) {
        HttpSession previous = request.getSession(false);
        if (previous != null) {
            previous.invalidate();
        }
        HttpSession session = request.getSession(true);
        Duration idle = rememberMe ? properties.rememberMe() : properties.sessionIdle();
        session.setMaxInactiveInterval((int) idle.toSeconds());
        if (rememberMe) {
            session.setAttribute(KEEP_SIGNED_IN, Boolean.TRUE);
            // Read by Spring Session's cookie serializer: the session cookie becomes persistent.
            request.setAttribute(SpringSessionRememberMeServices.REMEMBER_ME_LOGIN_ATTR, Boolean.TRUE);
        }
        // Lets a staff member set up an authenticator shortly after entering the password (MfaService).
        session.setAttribute(MfaService.PASSWORD_AT, java.time.Instant.now().getEpochSecond());
        epochs.stamp(session, principal.id());
        Authentication authentication = saveContext(request, response, principal, authorities);
        csrfStrategy.onAuthentication(authentication, request, response);
        // Write the new token cookie now: the next request may be a POST (the staff code step) with no
        // page load in between to pick it up.
        if (request.getAttribute(CsrfToken.class.getName()) instanceof CsrfToken token) {
            token.getToken();
        }
        for (SignInListener listener : listeners) {
            try {
                listener.signedIn(principal.id(), request, response);
            } catch (RuntimeException e) {
                log.warn("Sign-in listener {} failed for user {}: {}", listener.getClass().getSimpleName(), principal.id(),
                        e.getMessage());
            }
        }
    }

    /** Replaces the permissions in the current session, for example after the email is verified. */
    void refresh(HttpServletRequest request, HttpServletResponse response, AccountPrincipal principal,
                 List<GrantedAuthority> authorities) {
        saveContext(request, response, principal, authorities);
    }

    /** Gives the current session a new ID, keeping the user signed in. */
    void rotateSessionId(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            if (Boolean.TRUE.equals(session.getAttribute(KEEP_SIGNED_IN))) {
                // A new id means a new cookie: it must last as long as the one it replaces.
                request.setAttribute(SpringSessionRememberMeServices.REMEMBER_ME_LOGIN_ATTR, Boolean.TRUE);
            }
            request.changeSessionId();
        }
    }

    void signOut(HttpServletRequest request, HttpServletResponse response) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
        csrfLogout.logout(request, response, authentication);
    }

    /** Ends every session of the user except {@code keep} (null to end all). */
    void endSessions(long userId, HttpSession keep) {
        epochs.raise(userId);
        String keepSessionId = keep == null ? null : keep.getId();
        if (keep != null) {
            epochs.stamp(keep, userId);
        }
        try {
            sessions.findByPrincipalName(Long.toString(userId)).keySet().stream()
                    .filter(id -> !id.equals(keepSessionId))
                    .forEach(sessions::deleteById);
        } catch (RuntimeException e) {
            // Sessions are in Redis. Those still there are refused from now on (SessionEpochs).
            log.warn("Could not end other sessions for user {}: {}", userId, com.blockandsole.shared.error.LogSafe.of(e));
        }
    }

    private Authentication saveContext(HttpServletRequest request, HttpServletResponse response,
                                       AccountPrincipal principal, List<GrantedAuthority> authorities) {
        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        contextRepository.saveContext(context, request, response);
        return authentication;
    }
}
