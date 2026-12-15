package com.blockandsole.shared.config;

import java.time.Duration;

/**
 * Declares one Redis cache: its name, expiry and the exact type it holds. Modules publish these as
 * beans; {@link CacheConfig} builds each cache with a typed JSON serializer (no class names in Redis)
 * and refuses caches that were not declared, so none is left without an expiry.
 */
public record CacheDefinition(String name, Duration ttl, Class<?> type) {
}
