package com.velan.production.engineering.internal.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record TemplateApplyReportRecord(
        UUID id,
        UUID templateId,
        long templateVersion,
        String previewToken,
        UUID appliedBy,
        Instant appliedAt,
        int totalCount,
        int updatedCount,
        int skippedCount,
        int failedCount,
        List<TemplateApplyReportItemRecord> items) {
}
