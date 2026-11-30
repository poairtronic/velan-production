package com.velan.production.iam.api;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public record UserPermissionsResponse(
        UUID userId,
        String role,
        List<String> rolePermissions,
        List<OverrideItem> overrides,
        Set<String> effectivePermissions) {

    public record OverrideItem(
            String permission,
            String effect,
            String reason,
            UUID grantedBy,
            Instant grantedAt) {
    }
}
