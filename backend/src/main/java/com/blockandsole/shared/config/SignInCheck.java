package com.blockandsole.shared.config;

import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.Authentication;

/** Asked once per request that uses the sign-in: may this session still act for its account (D147)? */
public interface SignInCheck {

    boolean stillValid(Authentication authentication, HttpSession session);
}
