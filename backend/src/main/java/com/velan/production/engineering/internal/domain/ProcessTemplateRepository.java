package com.velan.production.engineering.internal.domain;

import com.velan.production.shared.persistence.PageQuery;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface ProcessTemplateRepository {

    PageQuery.PageResult<ProcessTemplateSummaryRecord> findPage(
            PageQuery pageQuery,
            ProcessTemplateStatus status,
            Boolean active,
            Boolean needsAttention,
            String q);

    Optional<ProcessTemplateSummaryRecord> findById(UUID id);

    List<ProcessTemplateStepViewRecord> findStepsByTemplateId(UUID templateId);

    boolean existsByCodeIgnoreCase(String code, UUID excludeId);

    boolean existsByNameIgnoreCase(String name, UUID excludeId);

    boolean hasInProgressProducts(UUID templateId);

    Map<UUID, OperationValidationInfo> findOperationValidationInfos(Set<UUID> operationIds);

    void insertTemplate(ProcessTemplate template);

    boolean updateTemplateWithVersion(ProcessTemplate updated, long expectedVersion);

    boolean bumpVersion(UUID templateId, long expectedVersion, Instant updatedAt);

    void replaceAllSteps(UUID templateId, List<ProcessTemplateStep> steps);

    void insertStepAtPosition(ProcessTemplateStep step);

    void updateStepOperation(UUID templateId, UUID stepId, UUID operationId);

    boolean deleteStepAndCompact(UUID templateId, UUID stepId);

    void reorderSteps(UUID templateId, List<UUID> orderedStepIds);

    PageQuery.PageResult<TemplateUsageItemRecord> findUsagePage(UUID templateId, PageQuery pageQuery);

    Map<String, Long> findUsageCountsByScStatus(UUID templateId);

    List<ProcessTemplateSummaryRecord> findSelectableTemplates();

    Map<UUID, List<ProcessTemplateStepViewRecord>> findStepsByTemplateIds(Set<UUID> templateIds);
}
