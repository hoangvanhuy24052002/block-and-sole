package com.blockandsole.shared.redis;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import org.springframework.data.redis.cache.CacheStatistics;
import org.springframework.data.redis.cache.CacheStatisticsCollector;
import org.springframework.data.redis.cache.RedisCacheWriter;

/**
 * A cache writer that skips Redis while {@link RedisBreaker} is paused: reads are misses (the page comes from
 * PostgreSQL), writes and evictions are skipped (entries expire by their time to live, as before). Failures still
 * reach the cache error handler, which logs them.
 */
public final class BreakerCacheWriter implements RedisCacheWriter {

    private final RedisCacheWriter delegate;
    private final RedisBreaker breaker;

    public BreakerCacheWriter(RedisCacheWriter delegate, RedisBreaker breaker) {
        this.delegate = delegate;
        this.breaker = breaker;
    }

    private <T> T call(String what, Supplier<T> action, T whenSkipped) {
        if (!breaker.allows()) {
            return whenSkipped;
        }
        try {
            T result = action.get();
            breaker.succeeded();
            return result;
        } catch (RuntimeException e) {
            breaker.failed(what, e);
            throw e;
        }
    }

    private void run(String what, Runnable action) {
        call(what, () -> {
            action.run();
            return null;
        }, null);
    }

    @Override
    public byte[] get(String name, byte[] key) {
        return call("cache get", () -> delegate.get(name, key), null);
    }

    @Override
    public byte[] get(String name, byte[] key, Duration ttl) {
        return call("cache get", () -> delegate.get(name, key, ttl), null);
    }

    @Override
    public byte[] get(String name, byte[] key, Supplier<byte[]> valueLoader, Duration ttl, boolean timeToIdleEnabled) {
        if (!breaker.allows()) {
            return valueLoader.get();
        }
        return call("cache get", () -> delegate.get(name, key, valueLoader, ttl, timeToIdleEnabled), null);
    }

    @Override
    public boolean supportsAsyncRetrieve() {
        return delegate.supportsAsyncRetrieve();
    }

    @Override
    public CompletableFuture<byte[]> retrieve(String name, byte[] key, Duration ttl) {
        return call("cache get", () -> delegate.retrieve(name, key, ttl), CompletableFuture.completedFuture(null));
    }

    @Override
    public void put(String name, byte[] key, byte[] value, Duration ttl) {
        run("cache put", () -> delegate.put(name, key, value, ttl));
    }

    @Override
    public CompletableFuture<Void> store(String name, byte[] key, byte[] value, Duration ttl) {
        return call("cache put", () -> delegate.store(name, key, value, ttl), CompletableFuture.completedFuture(null));
    }

    @Override
    public byte[] putIfAbsent(String name, byte[] key, byte[] value, Duration ttl) {
        return call("cache put", () -> delegate.putIfAbsent(name, key, value, ttl), null);
    }

    @Override
    public void evict(String name, byte[] key) {
        run("cache evict", () -> delegate.evict(name, key));
    }

    @Override
    public boolean evictIfPresent(String name, byte[] key) {
        return call("cache evict", () -> delegate.evictIfPresent(name, key), false);
    }

    @Override
    public void clear(String name, byte[] pattern) {
        run("cache clear", () -> delegate.clear(name, pattern));
    }

    @Override
    public boolean invalidate(String name, byte[] pattern) {
        return call("cache clear", () -> delegate.invalidate(name, pattern), false);
    }

    @Override
    public void clearStatistics(String name) {
        delegate.clearStatistics(name);
    }

    @Override
    public RedisCacheWriter withStatisticsCollector(CacheStatisticsCollector collector) {
        return new BreakerCacheWriter(delegate.withStatisticsCollector(collector), breaker);
    }

    @Override
    public CacheStatistics getCacheStatistics(String cacheName) {
        return delegate.getCacheStatistics(cacheName);
    }
}
