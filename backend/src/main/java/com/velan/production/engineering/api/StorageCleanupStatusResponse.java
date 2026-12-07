package com.velan.production.engineering.api;

import java.util.Map;

public record StorageCleanupStatusResponse(
        boolean enabled,
        String storageType,
        Map<String, Long> countsByStatus,
        Long oldestPendingAgeSeconds) {
}
