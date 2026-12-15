package com.blockandsole.auth;

import java.io.Serial;
import java.io.Serializable;
import org.springframework.security.core.AuthenticatedPrincipal;

/**
 * The signed-in user as stored in the session. {@link #getName()} is the user id, so the session
 * index survives an email change and other users' sessions can be found and ended.
 * Holds no password and no personal data beyond what the header shows. {@code mfaVerified} is true once
 * a staff member entered an authenticator or recovery code in this session.
 */
public record AccountPrincipal(long id, String firstName, boolean mfaVerified) implements AuthenticatedPrincipal, Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Override
    public String getName() {
        return Long.toString(id);
    }
}
