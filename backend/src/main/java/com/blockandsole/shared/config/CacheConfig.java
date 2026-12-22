package com.blockandsole.shared.config;

import com.blockandsole.shared.redis.BreakerCacheWriter;
import com.blockandsole.shared.redis.RedisBreaker;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.cache.autoconfigure.RedisCacheManagerBuilderCustomizer;
import org.springframework.cache.Cache;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.BatchStrategies;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;
import tools.jackson.databind.ObjectMapper;

/**
 * Redis caches. Rules from the spec: every entry expires, caches are evicted after the
 * database commit that changes them, and if Redis is down pages still load from PostgreSQL.
 */
@Configuration
@EnableCaching
public class CacheConfig implements CachingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(CacheConfig.class);

    private final AppProperties properties;

    public CacheConfig(AppProperties properties) {
        this.properties = properties;
    }

    @Bean
    RedisCacheConfiguration redisCacheConfiguration() {
        return RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(properties.cache().defaultTtl())
                .disableCachingNullValues()
                .prefixCacheNameWith("bs:cache:");
    }

    @Bean
    RedisCacheManagerBuilderCustomizer redisCacheManagerCustomizer(RedisCacheConfiguration base, ObjectMapper objectMapper,
                                                                    List<CacheDefinition> definitions,
                                                                    RedisConnectionFactory connectionFactory,
                                                                    RedisBreaker breaker) {
        return builder -> {
            // SCAN instead of KEYS when a whole cache is cleared, so Redis never blocks on a large keyspace.
            // Wrapped so a Redis outage costs one timeout, not one per call (RedisBreaker).
            // Immediate writes: by default an eviction may happen later, so the next page load could still show the
            // old price, and a Redis failure would go unnoticed by the breaker (D131).
            builder.cacheWriter(new BreakerCacheWriter(RedisCacheWriter.create(connectionFactory,
                    writer -> writer.batchStrategy(BatchStrategies.scan(500)).immediateWrites()), breaker));
            builder.transactionAware(); // evictions and puts run after the surrounding commit
            builder.disableCreateOnMissingCache(); // an undeclared cache is a bug, not a cache without expiry
            for (CacheDefinition d : definitions) {
                var serializer = new JacksonJsonRedisSerializer<>(objectMapper, d.type());
                builder.withCacheConfiguration(d.name(),
                        base.entryTtl(d.ttl()).serializeValuesWith(SerializationPair.fromSerializer(serializer)));
            }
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
