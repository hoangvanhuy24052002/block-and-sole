package com.blockandsole.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Single-use email tokens. A token is 256 random bits; only its SHA-256 is stored, so a database
 * leak does not reveal working links. Issuing a token retires older unused ones for the same purpose.
 */
@Component
class TokenService {

    enum Purpose { VERIFY_EMAIL, RESET_PASSWORD, CHANGE_EMAIL, INVITE }

    /** {@code newEmail} is set for CHANGE_EMAIL only. */
    record ValidToken(long id, long userId, String newEmail) {
    }

    private final JdbcClient jdbc;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    TokenService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Must run inside a transaction. Returns the raw token for the email link. */
    String issue(long userId, Purpose purpose, Duration ttl) {
        return issue(userId, purpose, ttl, null);
    }

    /** As {@link #issue(long, Purpose, Duration)}, remembering the new address of an email change. */
    String issue(long userId, Purpose purpose, Duration ttl, String newEmail) {
        Instant now = clock.instant();
        retireAll(userId, purpose);
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.sql("""
                        INSERT INTO user_token (user_id, purpose, token_hash, new_email, expires_at, created_at)
                        VALUES (:userId, :purpose, :hash, :newEmail, :expires, :now)
                        """)
                .param("userId", userId)
                .param("purpose", purpose.name())
                .param("hash", hash(raw))
                .param("newEmail", newEmail)
                .param("expires", Timestamp.from(now.plus(ttl)))
                .param("now", Timestamp.from(now))
                .update();
        return raw;
    }

    /** Finds an unused, unexpired token and locks it, so two clicks cannot both use it. */
    Optional<ValidToken> findValid(String raw, Purpose purpose) {
        if (raw == null || raw.length() < 20 || raw.length() > 100) {
            return Optional.empty();
        }
        return jdbc.sql("""
                        SELECT id, user_id, new_email FROM user_token
                        WHERE token_hash = :hash AND purpose = :purpose AND used_at IS NULL AND expires_at > :now
                        FOR UPDATE
                        """)
                .param("hash", hash(raw))
                .param("purpose", purpose.name())
                .param("now", Timestamp.from(clock.instant()))
                .query(ValidToken.class)
                .optional();
    }

    /** Marks every unused token of this purpose for the user as used, including the one just consumed. */
    void retireAll(long userId, Purpose purpose) {
        jdbc.sql("UPDATE user_token SET used_at = :now WHERE user_id = :userId AND purpose = :purpose AND used_at IS NULL")
                .param("now", Timestamp.from(clock.instant()))
                .param("userId", userId)
                .param("purpose", purpose.name())
                .update();
    }

    static String hash(String raw) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }
}
