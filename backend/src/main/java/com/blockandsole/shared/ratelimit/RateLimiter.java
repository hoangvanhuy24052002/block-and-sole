package com.blockandsole.shared.ratelimit;

import com.blockandsole.shared.redis.RedisBreaker;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Fixed-window counters in Redis. Keys hold a SHA-256 of the identifier, so emails and IP
 * addresses never appear in Redis in clear text.
 * <p>
 * If Redis is unavailable the limiter lets the request through and logs a warning: limits are a
 * second line of defence, and the durable account lockout lives in PostgreSQL.
 */
@Component
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    private static final RedisScript<Long> INCREMENT = RedisScript.of("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            return count
            """, Long.class);

    private final StringRedisTemplate redis;
    private final RedisBreaker breaker;

    public RateLimiter(StringRedisTemplate redis, RedisBreaker breaker) {
        this.redis = redis;
        this.breaker = breaker;
    }

    /** One limit: at most {@code max} calls per {@code window} for each identifier. */
    public record Limit(String name, int max, Duration window) {
    }

    /** Counts one call and returns {@code true} while the identifier is within the limit. */
    public boolean tryAcquire(Limit limit, String identifier) {
        String key = "bs:rl:" + limit.name() + ":" + sha256(identifier);
        if (!breaker.allows()) {
            return true; // Redis paused after a failure: fail open without waiting for a timeout
        }
        try {
            Long count = redis.execute(INCREMENT, List.of(key), String.valueOf(limit.window().toMillis()));
            breaker.succeeded();
            return count == null || count <= limit.max();
        } catch (RuntimeException e) {
            breaker.failed("rate limit", e);
            log.warn("Rate limiter unavailable for '{}', allowing the request: {}", limit.name(), e.getMessage());
            return true;
        }
    }

    /** Counts one call and throws {@link ErrorCode#RATE_LIMITED} with {@code message} once over the limit. */
    public void acquire(Limit limit, String identifier, String message) {
        if (!tryAcquire(limit, identifier)) {
            throw new ApiException(ErrorCode.RATE_LIMITED, message);
        }
    }

    /** Forgets the count for an identifier, for example after a successful sign-in. */
    public void reset(Limit limit, String identifier) {
        if (!breaker.allows()) {
            return;
        }
        try {
            redis.delete("bs:rl:" + limit.name() + ":" + sha256(identifier));
        } catch (RuntimeException e) {
            log.warn("Rate limiter unavailable for '{}' reset: {}", limit.name(), e.getMessage());
        }
    }

    static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }
}
