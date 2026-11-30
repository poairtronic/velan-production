package com.velan.production.iam.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record RoleDetailResponse(
        UUID id,
        String name,
        String description,
        List<String> permissions,
        Instant createdAt) {
}
