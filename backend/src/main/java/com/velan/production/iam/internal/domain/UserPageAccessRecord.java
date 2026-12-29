package com.velan.production.iam.internal.domain;

import com.velan.production.shared.security.domain.PageAccessLevel;
import java.time.Instant;
import java.util.UUID;

public record UserPageAccessRecord(
        UUID userId,
        String pageKey,
        PageAccessLevel accessLevel,
        String reason,
        UUID updatedBy,
        Instant updatedAt) {
}
