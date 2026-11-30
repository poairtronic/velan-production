package com.velan.production.iam.api;

import com.velan.production.iam.api.domain.ModuleAccessState;
import com.velan.production.iam.api.domain.PermissionSource;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record UserAccessResponse(
        UUID userId,
        String role,
        List<ModuleAccessItem> modules) {

    public record ModuleAccessItem(
            String module,
            String displayName,
            String description,
            ModuleAccessState state,
            List<PermissionAccessItem> permissions) {
    }

    public record PermissionAccessItem(
            String code,
            String description,
            boolean effective,
            PermissionSource source,
            String reason,
            UUID grantedBy,
            Instant grantedAt) {
    }
}
