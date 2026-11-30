package com.velan.production.iam.internal.domain;

import java.time.Instant;
import java.util.UUID;

public record RoleRecord(
        UUID id,
        String name,
        String description,
        Instant createdAt,
        int permissionCount) {
}
