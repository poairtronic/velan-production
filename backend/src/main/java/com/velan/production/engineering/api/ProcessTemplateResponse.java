package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.domain.ProcessTemplateStatus;
import java.time.Instant;
import java.util.UUID;

public record ProcessTemplateResponse(
        UUID id,
        String code,
        String name,
        String description,
        ProcessTemplateStatus status,
        boolean active,
        long version,
        long stepCount,
        long usageCount,
        boolean needsAttention,
        Instant createdAt,
        Instant updatedAt) {
}
