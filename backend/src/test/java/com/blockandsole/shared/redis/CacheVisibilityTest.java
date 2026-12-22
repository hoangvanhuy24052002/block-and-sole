package com.blockandsole.shared.redis;

import static org.assertj.core.api.Assertions.assertThat;

import com.blockandsole.IntegrationTest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.data.redis.cache.RedisCache;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.test.util.AopTestUtils;

/**
 * A cleared entry must be gone for the very next page load (spec section 7: a published shoe appears at once).
 * Since Spring Data Redis 4 a cache writer may do its work later unless told otherwise (D131).
 */
@IntegrationTest
class CacheVisibilityTest {

    @Autowired CacheManager caches;

    @Test
    void writesAndEvictionsAreVisibleToTheNextRead() {
        String name = caches.getCacheNames().iterator().next();
        RedisCacheWriter writer = ((RedisCache) nativeCache(name)).getNativeCache();
        byte[] key = "bs:cache:visibility-test".getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < 500; i++) {
            byte[] value = ("v" + i).getBytes(StandardCharsets.UTF_8);
            writer.put(name, key, value, Duration.ofMinutes(1));
            assertThat(writer.get(name, key)).as("put %d", i).isEqualTo(value);
            writer.evict(name, key);
            assertThat(writer.get(name, key)).as("evict %d", i).isNull();
        }
        writer.put(name, key, new byte[] {1}, Duration.ofMinutes(1));
        writer.clear(name, "bs:cache:visibility-*".getBytes(StandardCharsets.UTF_8));
        assertThat(writer.get(name, key)).isNull();
    }

    private Object nativeCache(String name) {
        Object cache = caches.getCache(name);
        // The manager wraps each cache so that evictions wait for the commit.
        return cache instanceof org.springframework.cache.transaction.TransactionAwareCacheDecorator wrapped
                ? wrapped.getTargetCache() : AopTestUtils.getUltimateTargetObject(cache);
    }
}
