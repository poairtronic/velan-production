package com.velan.production.iam.api;

import java.time.Instant;
import java.util.UUID;

public record SectionResponse(
        UUID id,
        String code,
        String name,
        boolean active,
        Instant createdAt,
        Instant updatedAt) {
}
