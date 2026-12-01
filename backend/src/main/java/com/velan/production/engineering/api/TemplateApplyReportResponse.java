package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.domain.TemplateApplyOutcome;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record TemplateApplyReportResponse(
        UUID reportId,
        UUID templateId,
        long templateVersion,
        boolean applyToExisting,
        String previewToken,
        UUID appliedBy,
        Instant appliedAt,
        int totalCount,
        int updatedCount,
        int skippedCount,
        int failedCount,
        List<Item> items) {

    public record Item(
            UUID scId,
            String scNumber,
            UUID scProductId,
            UUID productId,
            String productName,
            TemplateApplyOutcome outcome,
            Integer maxStartedStepOrder,
            String reason) {
    }
}
