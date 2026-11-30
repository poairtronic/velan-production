package com.velan.production.iam.internal.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface UserAccessRepository {

    List<UserOverrideRecord> findOverridesByUserId(UUID userId);

    void upsertOverrides(
            UUID userId,
            List<String> permissions,
            PermissionEffect effect,
            String reason,
            UUID grantedBy,
            Instant now);

    int deleteOverrides(UUID userId, List<String> permissions);

    int deleteAllOverrides(UUID userId);
}
