package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.domain.TemplateApplyVerdict;
import java.util.List;
import java.util.UUID;

public record TemplateApplyPreviewResponse(
        UUID templateId,
        long templateVersion,
        String previewToken,
        int totalCount,
        int applicableCount,
        int skippedCount,
        List<Item> items) {

    public record Item(
            UUID scId,
            String scNumber,
            UUID scProductId,
            UUID productId,
            String productName,
            int maxStartedStepOrder,
            TemplateApplyVerdict verdict,
            String reason) {
    }
}
