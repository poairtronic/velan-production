package com.velan.production.engineering.internal.domain;

import java.time.Instant;
import java.util.UUID;

public record ChecklistRecord(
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
