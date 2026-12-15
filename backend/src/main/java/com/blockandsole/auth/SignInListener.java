package com.blockandsole.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Called after a password sign-in has started the new session, for example to combine a guest bag into
 * the account. Implementations must not throw: a failure here must never stop the sign-in.
 */
public interface SignInListener {

    void signedIn(long userId, HttpServletRequest request, HttpServletResponse response);
}
