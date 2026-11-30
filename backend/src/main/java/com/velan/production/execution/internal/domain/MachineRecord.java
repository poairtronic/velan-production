package com.velan.production.execution.internal.domain;

import java.time.Instant;
import java.util.UUID;

public record MachineRecord(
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
