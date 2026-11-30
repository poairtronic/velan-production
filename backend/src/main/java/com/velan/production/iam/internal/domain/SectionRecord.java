package com.velan.production.iam.internal.domain;

import java.time.Instant;
import java.util.UUID;

public record SectionRecord(
        UUID id,
        String code,
        String name,
        boolean active,
        Instant createdAt,
        Instant updatedAt) {
}
