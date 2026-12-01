package com.velan.production.engineering.internal.domain;

import java.util.UUID;

public record TemplateApplyReportItemRecord(
        UUID id,
        UUID reportId,
        UUID scId,
        String scNumber,
        UUID scProductId,
        UUID productId,
        String productName,
        TemplateApplyOutcome outcome,
        Integer maxStartedStepOrder,
        String reason) {
}
