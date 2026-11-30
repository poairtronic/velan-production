package com.velan.production.execution.api;

import java.time.Instant;
import java.util.UUID;

public record MachineResponse(
        UUID id,
        String code,
        String name,
        UUID sectionId,
        String sectionName,
        boolean active,
        long usageCount,
        Instant createdAt,
        Instant updatedAt) {
}
