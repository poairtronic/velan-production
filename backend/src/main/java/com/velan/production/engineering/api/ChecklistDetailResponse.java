package com.velan.production.engineering.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ChecklistDetailResponse(
        UUID id,
        String code,
        String name,
        String description,
        boolean active,
        long usageCount,
        long parameterCount,
        List<ChecklistParameterResponse> parameters,
        Instant createdAt,
        Instant updatedAt) {
}
