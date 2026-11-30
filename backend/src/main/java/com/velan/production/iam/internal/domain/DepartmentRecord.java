package com.velan.production.iam.internal.domain;

import java.time.Instant;
import java.util.UUID;

public record DepartmentRecord(
        UUID id,
        String code,
        String name,
        boolean active,
        Instant createdAt,
        Instant updatedAt) {
}
