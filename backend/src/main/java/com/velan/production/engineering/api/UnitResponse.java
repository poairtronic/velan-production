package com.velan.production.engineering.api;

import java.time.Instant;
import java.util.UUID;

public record UnitResponse(
        UUID id,
        String code,
        String name,
        boolean active,
        long usageCount,
        Instant createdAt,
        Instant updatedAt) {
}
