package com.velan.production.iam.internal.domain;

import com.velan.production.shared.persistence.PageQuery;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface SectionRepository {

    PageQuery.PageResult<SectionRecord> findPage(PageQuery pageQuery, Boolean active, String q);

    Optional<SectionRecord> findById(UUID id);

    boolean existsByCode(String code, UUID excludeId);

    SectionRecord insert(UUID id, String code, String name, Instant now);

    SectionRecord update(UUID id, String code, String name, Instant now);

    SectionRecord updateActive(UUID id, boolean active, Instant now);

    SectionBlockingCounts countBlockingReferences(UUID sectionId);

    record SectionBlockingCounts(long activeUsers, long activeOperations, long activeMachines) {

        public boolean hasBlockers() {
            return activeUsers > 0 || activeOperations > 0 || activeMachines > 0;
        }
    }
}
