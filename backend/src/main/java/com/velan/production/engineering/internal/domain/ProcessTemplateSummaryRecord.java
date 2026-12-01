package com.velan.production.engineering.internal.domain;

import java.time.Instant;
import java.util.UUID;

public record ProcessTemplateSummaryRecord(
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

    public ProcessTemplate toDomain() {
        return new ProcessTemplate(id, code, name, description, status, active, version, createdAt, updatedAt);
    }
}
