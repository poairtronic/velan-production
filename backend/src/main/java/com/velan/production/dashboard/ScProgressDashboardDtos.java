package com.velan.production.dashboard;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * DTOs for Phase 39.6 SC Progress & Designer Readiness Dashboard (Q39-18, Q39-19, Q39-20).
 */
public final class ScProgressDashboardDtos {

    private ScProgressDashboardDtos() {
    }

    public record ScProgressDashboardResponse(
            long totalActiveScs,
            long nearCompleteScCount,
            long packedProductCount,
            long deliveredScCount,
            List<ScProgressItem> scProgressItems,
            List<ProductProgressItem> productProgressItems,
            List<ScProgressItem> nearCompleteScs,
            ReadinessSummary readiness) {
    }

    public record ScProgressItem(
            UUID scId,
            String scNumber,
            String scStatus,
            String lifecycleStage,
            Instant deliveredAt,
            long resolvedOps,
            long totalOps,
            double completionPercent,
            boolean nearComplete) {
    }

    public record ProductProgressItem(
            UUID scProductId,
            UUID scId,
            String scNumber,
            UUID productId,
            String productName,
            Instant packedAt,
            long resolvedOps,
            long totalOps,
            double completionPercent) {
    }

    public record ReadinessSummary(
            long missingTemplateCount,
            long missingDrawingCount,
            long missingToleranceCount,
            List<ReadinessMissingItem> missingTemplateItems,
            List<ReadinessMissingItem> missingDrawingItems,
            List<ReadinessMissingItem> missingToleranceItems) {
    }

    public record ReadinessMissingItem(
            UUID scProductId,
            UUID scId,
            String scNumber,
            UUID productId,
            String productName) {
    }
}
