package com.velan.production.dashboard;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/**
 * Caffeine in-memory cache for dashboard sections (TTL 30s, key = userId + section + filters).
 * No caching for OPERATOR; refresh=true bypasses cache for PM and ADMIN only.
 */
@Component
public class DashboardCacheService {

    private final Cache<String, Object> cache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(30))
            .maximumSize(1_000)
            .build();

    @SuppressWarnings("unchecked")
    public <T> T getOrCompute(
            AuthenticatedUser user,
            String section,
            String filterKey,
            boolean refresh,
            Supplier<T> loader) {

        List<String> roles = user != null && user.roles() != null ? user.roles() : List.of();
        if (refresh && !roles.contains("PM") && !roles.contains("ADMIN")) {
            throw new AccessDeniedException("Only PM and ADMIN may bypass dashboard cache with refresh=true");
        }

        boolean isOperatorOnly = roles.contains("OPERATOR") && !roles.contains("PM") && !roles.contains("ADMIN");
        if (isOperatorOnly || user == null || user.userId() == null) {
            return loader.get();
        }

        String key = user.userId() + ":" + section + ":" + filterKey;
        if (refresh) {
            T fresh = loader.get();
            cache.put(key, fresh);
            return fresh;
        }
        return (T) cache.get(key, k -> loader.get());
    }
}
