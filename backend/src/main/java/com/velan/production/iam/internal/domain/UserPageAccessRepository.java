package com.velan.production.iam.internal.domain;

import com.velan.production.shared.security.domain.PageAccessLevel;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface UserPageAccessRepository {

    record PageAccessUpdate(String pageKey, PageAccessLevel accessLevel) {
    }

    List<UserPageAccessRecord> findByUserId(UUID userId);

    void upsertAll(UUID userId, List<PageAccessUpdate> updates, String reason, UUID updatedBy, Instant now);

    void deleteByKeys(UUID userId, Collection<String> pageKeys);

    void deleteAllByUserId(UUID userId);
}
