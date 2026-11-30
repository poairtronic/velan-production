package com.velan.production.engineering.internal.domain;

import java.time.Instant;
import java.util.UUID;

public record UnitRecord(
        UUID id,
        String code,
        String name,
        boolean active,
        long usageCount,
        Instant createdAt,
        Instant updatedAt) {
}
