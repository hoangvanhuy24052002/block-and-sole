package com.blockandsole.auth;

import com.blockandsole.shared.config.SignInCheck;
import jakarta.servlet.http.HttpSession;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * Ends sign-ins for certain (D147): each session remembers the account's {@code session_epoch} from when it started,
 * and raising that number in PostgreSQL ends them all, whatever Redis does. An account that is no longer active has
 * no valid sign-in either.
 */
@Component
class SessionEpochs implements SignInCheck {

    static final String ATTRIBUTE = "auth.epoch";

    private final JdbcClient jdbc;

    SessionEpochs(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Marks a session as started now. */
    void stamp(HttpSession session, long userId) {
        session.setAttribute(ATTRIBUTE, jdbc.sql("SELECT session_epoch FROM app_user WHERE id = :id")
                .param("id", userId).query(Integer.class).optional().orElse(0));
    }

    /** Every session started before now stops being valid once the caller's change commits. */
    void raise(long userId) {
        jdbc.sql("UPDATE app_user SET session_epoch = session_epoch + 1 WHERE id = :id").param("id", userId).update();
    }

    @Override
    public boolean stillValid(Authentication authentication, HttpSession session) {
        if (!(authentication.getPrincipal() instanceof AccountPrincipal principal)) {
            return true;
        }
        int started = session.getAttribute(ATTRIBUTE) instanceof Integer epoch ? epoch : 0;
        return jdbc.sql("SELECT session_epoch FROM app_user WHERE id = :id AND status = 'ACTIVE'")
                .param("id", principal.id()).query(Integer.class).optional()
                .map(now -> now == started).orElse(false);
    }
}
