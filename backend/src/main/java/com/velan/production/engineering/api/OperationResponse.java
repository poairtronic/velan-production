package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.domain.OperationKind;
import java.time.Instant;
import java.util.UUID;

public record OperationResponse(
        UUID id,
        String code,
        String name,
        UUID sectionId,
        String sectionName,
        OperationKind kind,
        boolean active,
        long usageCount,
        long checklistCount,
        long directParameterCount,
        long effectiveParameterCount,
        long machineCount,
        Instant createdAt,
        Instant updatedAt) {
}
