package com.velan.production.engineering.api;

import java.time.Instant;
import java.util.UUID;

public record ChecklistResponse(
        UUID id,
        String code,
        String name,
        String description,
        boolean active,
        long usageCount,
        long parameterCount,
        Instant createdAt,
        Instant updatedAt) {
}
