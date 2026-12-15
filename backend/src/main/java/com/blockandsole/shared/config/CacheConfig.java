package com.blockandsole.shared.config;

import java.time.Duration;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.cache.RedisCacheManagerBuilderCustomizer;
import org.springframework.cache.Cache;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;

/**
 * Redis caches. Rules from the spec: every entry expires, caches are evicted after the
 * database commit that changes them, and if Redis is down pages still load from PostgreSQL.
 */
@Configuration
@EnableCaching
public class CacheConfig implements CachingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(CacheConfig.class);

    /** Cache names with their own expiry. Add new caches here so none is left without a TTL. */
    public static final Map<String, Duration> CACHE_TTLS = Map.of(
            CacheNames.SITE_INFO, Duration.ofMinutes(5));

    private final AppProperties properties;

    public CacheConfig(AppProperties properties) {
        this.properties = properties;
    }

    @Bean
    RedisCacheConfiguration redisCacheConfiguration() {
        return RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(properties.cache().defaultTtl())
                .disableCachingNullValues()
                .prefixCacheNameWith("bs:cache:")
                .serializeValuesWith(SerializationPair.fromSerializer(
                        GenericJackson2JsonRedisSerializer.builder().build()));
    }

    @Bean
    RedisCacheManagerBuilderCustomizer redisCacheManagerCustomizer(RedisCacheConfiguration base) {
        return builder -> {
            builder.transactionAware(); // evictions and puts run after the surrounding commit
            CACHE_TTLS.forEach((name, ttl) -> builder.withCacheConfiguration(name, base.entryTtl(ttl)));
        };
    }

    /** A cache failure is logged and the call falls through to the database. */
    @Override
    public CacheErrorHandler errorHandler() {
        return new CacheErrorHandler() {
            @Override
            public void handleCacheGetError(RuntimeException e, Cache cache, Object key) {
                log.warn("Cache get failed for {}: {}", cache.getName(), e.getMessage());
            }

            @Override
            public void handleCachePutError(RuntimeException e, Cache cache, Object key, Object value) {
                log.warn("Cache put failed for {}: {}", cache.getName(), e.getMessage());
            }

            @Override
            public void handleCacheEvictError(RuntimeException e, Cache cache, Object key) {
                log.error("Cache evict failed for {}; entry will expire by TTL: {}", cache.getName(), e.getMessage());
            }

            @Override
            public void handleCacheClearError(RuntimeException e, Cache cache) {
                log.error("Cache clear failed for {}; entries will expire by TTL: {}", cache.getName(), e.getMessage());
            }
        };
    }
}
