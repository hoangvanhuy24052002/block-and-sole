package com.blockandsole.auth;

import jakarta.validation.constraints.Min;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * {@code app.auth.*}: sign-in rules chosen with the owner (docs/DECISIONS.md D21–D24).
 *
 * @param sessionIdle       a normal session ends after this much inactivity
 * @param rememberMe        a "Keep me signed in" session ends after this much inactivity
 * @param lockoutThreshold  consecutive wrong passwords that pause an account
 * @param lockoutDuration   how long the pause lasts
 * @param verifyTokenTtl    lifetime of an email verification link
 * @param resetTokenTtl     lifetime of a password reset link
 * @param maxAddresses      saved addresses per customer
 * @param mfaEncryptionKey  base64 of 32 random bytes; encrypts authenticator secrets (environment only)
 * @param emailChangeTtl    lifetime of the link that confirms a new email address
 * @param inviteTtl         lifetime of a staff invitation link (owner's choice: 7 days)
 */
@Validated
@ConfigurationProperties(prefix = "app.auth")
public record AuthProperties(
        @DefaultValue("2h") Duration sessionIdle,
        @DefaultValue("30d") Duration rememberMe,
        @Min(3) @DefaultValue("10") int lockoutThreshold,
        @DefaultValue("15m") Duration lockoutDuration,
        @DefaultValue("48h") Duration verifyTokenTtl,
        @DefaultValue("30m") Duration resetTokenTtl,
        @Min(1) @DefaultValue("10") int maxAddresses,
        @jakarta.validation.constraints.NotBlank String mfaEncryptionKey,
        @DefaultValue("24h") Duration emailChangeTtl,
        @DefaultValue("7d") Duration inviteTtl) {
}
