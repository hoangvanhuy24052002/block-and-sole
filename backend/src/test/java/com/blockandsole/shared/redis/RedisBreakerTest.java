package com.blockandsole.shared.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.blockandsole.shared.ratelimit.RateLimiter;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/** A Redis outage costs one timeout, then Redis is skipped for 30 s and tried again (Phase 16b). */
class RedisBreakerTest {

    private Instant now = Instant.parse("2026-12-21T12:00:00Z");
    private final Clock clock = new Clock() {
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    };
    private final RedisBreaker breaker = new RedisBreaker(clock);
    private static final byte[] KEY = {1};

    @Test
    void cacheReadsAreMissesWhilePausedAndRedisIsTriedAgainAfterThePause() {
        RedisCacheWriter redis = mock(RedisCacheWriter.class);
        BreakerCacheWriter writer = new BreakerCacheWriter(redis, breaker);
        when(redis.get("products", KEY)).thenThrow(new RedisConnectionFailureException("down"));

        assertThatThrownBy(() -> writer.get("products", KEY)).isInstanceOf(RedisConnectionFailureException.class);
        // Paused: no call reaches Redis, nothing is thrown, the caller loads from the database.
        assertThat(writer.get("products", KEY)).isNull();
        writer.put("products", KEY, new byte[] {2}, Duration.ofMinutes(1));
        writer.evict("products", KEY);
        writer.clear("products", KEY);
        assertThat(writer.evictIfPresent("products", KEY)).isFalse();
        assertThat(writer.invalidate("products", KEY)).isFalse();
        assertThat(writer.get("products", KEY, () -> new byte[] {9}, Duration.ofMinutes(1), false)).containsExactly(9);
        verify(redis, times(1)).get("products", KEY);
        verify(redis, never()).put(any(), any(), any(), any());
        verify(redis, never()).evict(any(), any());
        verify(redis, never()).clear(any(), any());
        verify(redis, never()).evictIfPresent(any(), any());
        verify(redis, never()).invalidate(any(), any());

        now = now.plus(RedisBreaker.PAUSE);
        doReturn(new byte[] {7}).when(redis).get("products", KEY);
        assertThat(writer.get("products", KEY)).containsExactly(7);
        assertThat(breaker.allows()).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void rateLimitsFailOpenWithoutWaitingWhilePaused() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), any(List.class), any(Object[].class)))
                .thenThrow(new RedisConnectionFailureException("down"));
        RateLimiter limiter = new RateLimiter(redis, breaker);
        RateLimiter.Limit limit = new RateLimiter.Limit("test", 1, Duration.ofMinutes(1));

        assertThat(limiter.tryAcquire(limit, "a")).isTrue();
        assertThat(limiter.tryAcquire(limit, "a")).isTrue();
        assertThat(limiter.tryAcquire(limit, "a")).isTrue();
        verify(redis, times(1)).execute(any(RedisScript.class), any(List.class), any(Object[].class));
    }
}
