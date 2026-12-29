package com.velan.production.iam.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record UserPageAccessResponse(
        UUID userId,
        String role,
        boolean lockedToFullAccess,
        List<PageGroupItem> groups) {

    public record PageGroupItem(
            String group,
            List<PageAccessItem> pages) {
    }

    public record PageAccessItem(
            String key,
            String label,
            String description,
            String routePath,
            String defaultLevel,
            String effectiveLevel,
            boolean customized,
            boolean alwaysFullAccess,
            String reason,
            UUID updatedBy,
            Instant updatedAt) {
    }
}
