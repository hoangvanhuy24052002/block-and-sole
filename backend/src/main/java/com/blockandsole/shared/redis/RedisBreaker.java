package com.blockandsole.shared.redis;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Short-circuit for Redis outages (Phase 16b). Caches and rate limits fall back when Redis fails, but each call
 * would still wait for the 2 s timeout. After one failure, callers skip Redis for {@link #PAUSE} and go straight
 * to their fallback; the first call after the pause tries Redis again. Sessions are not covered: without Redis
 * nobody can stay signed in anyway.
 */
@Component
public class RedisBreaker {

    static final Duration PAUSE = Duration.ofSeconds(30);
    private static final Logger log = LoggerFactory.getLogger(RedisBreaker.class);

    private final Clock clock;
    /** While set and in the future, Redis is skipped. */
    private final AtomicReference<Instant> skipUntil = new AtomicReference<>();

    public RedisBreaker(Clock clock) {
        this.clock = clock;
    }

    /** {@code true} when callers should use Redis; {@code false} during a pause after a failure. */
    public boolean allows() {
        Instant until = skipUntil.get();
        return until == null || !clock.instant().isBefore(until);
    }

    public void failed(String what, RuntimeException e) {
        Instant previous = skipUntil.getAndSet(clock.instant().plus(PAUSE));
        if (previous == null) {
            log.warn("Redis unavailable ({}), skipping it for {} s: {}", what, PAUSE.toSeconds(), e.getMessage());
        }
    }

    public void succeeded() {
        if (skipUntil.getAndSet(null) != null) {
            log.info("Redis is back");
        }
    }
}
