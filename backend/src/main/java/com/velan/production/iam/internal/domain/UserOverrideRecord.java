package com.velan.production.iam.internal.domain;

import java.time.Instant;
import java.util.UUID;

public record UserOverrideRecord(
        UUID id,
        UUID userId,
        String permission,
        PermissionEffect effect,
        String reason,
        UUID grantedBy,
        Instant grantedAt) {
}
