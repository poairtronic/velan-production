package com.velan.production.iam.api;

import java.time.Instant;
import java.util.UUID;

public record RoleSummaryResponse(
        UUID id,
        String name,
        String description,
        int permissionCount,
        Instant createdAt) {
}
