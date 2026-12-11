package com.velan.production.engineering.internal.domain;

import com.velan.production.shared.persistence.PageQuery;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TemplateApplyRepository {

    List<InProgressProductSnapshot> findInProgressProductsForTemplate(UUID templateId);

    Optional<InProgressProductSnapshot> lockAndLoadInProgressProduct(UUID scProductId, UUID templateId);

    default boolean hasPhase33OperationControls(UUID scProductId) {
        return false;
    }

    void applyUnlockedTailToProduct(
            UUID scId,
            UUID scProductId,
            UUID templateId,
            int maxStartedOrdinal,
            List<ProcessTemplateStep> newTemplateSteps);

    Optional<TemplateApplyReportRecord> findReportByTemplateAndToken(UUID templateId, String previewToken);

    Optional<TemplateApplyReportRecord> findReportById(UUID templateId, UUID reportId);

    PageQuery.PageResult<TemplateApplyReportRecord> findReportsPage(UUID templateId, PageQuery pageQuery);

    void insertReportHeader(TemplateApplyReportRecord report);

    void insertReportItem(TemplateApplyReportItemRecord item);

    void batchInsertReportItems(List<TemplateApplyReportItemRecord> items);

    void updateReportCounts(UUID reportId, int updatedCount, int skippedCount, int failedCount);
}
