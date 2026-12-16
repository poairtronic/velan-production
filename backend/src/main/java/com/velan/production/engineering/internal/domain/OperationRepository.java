package com.velan.production.engineering.internal.domain;

import com.velan.production.shared.persistence.PageQuery;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OperationRepository {

    PageQuery.PageResult<OperationRecord> findPage(
            PageQuery pageQuery,
            Boolean active,
            UUID sectionId,
            OperationKind kind,
            String q);

    Optional<OperationRecord> findById(UUID id);

    boolean existsByCodeIgnoreCase(String code);

    Optional<Boolean> findSectionActive(UUID sectionId);

    List<OperationTemplateUsageRecord> findUsedByTemplates(UUID operationId);

    OperationRecord insert(UUID id, String code, String name, UUID sectionId, OperationKind kind, Instant now);

    OperationRecord update(UUID id, String name, UUID sectionId, OperationKind kind, Instant now);

    OperationRecord updateActive(UUID id, boolean active, Instant now);

    OperationRecord updateTargetDays(UUID id, Integer targetDays, Instant now);

    int bulkUpdateTargetDays(List<UUID> ids, Integer targetDays, Instant now);
}
