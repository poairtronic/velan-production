package com.velan.production.dashboard;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * DTOs for Phase 39.5 Quality Dashboard (Q39-17, Q39-20).
 */
public final class QualityDashboardDtos {

    private QualityDashboardDtos() {
    }

    public record QualityDashboardResponse(
            long outOfToleranceCount,
            long decisionsWaitingCount,
            long rejectionCount,
            long reworkAndExtraCount,
            List<OutOfToleranceItem> outOfToleranceItems,
            List<DecisionWaitingItem> decisionsWaiting,
            List<DispositionItem> rejections,
            List<DispositionItem> reworkAndExtras) {
    }

    public record OutOfToleranceItem(
            UUID pieceOperationId,
            UUID pieceId,
            String serialNumber,
            UUID scId,
            String scNumber,
            UUID productId,
            String productName,
            UUID operationId,
            String operationCode) {
    }

    public record DecisionWaitingItem(
            UUID exceptionId,
            UUID pieceOperationId,
            UUID pieceId,
            String serialNumber,
            UUID scId,
            String scNumber,
            String exceptionType,
            Instant raisedAt) {
    }

    public record DispositionItem(
            UUID dispositionId,
            UUID pieceOperationId,
            UUID pieceId,
            String serialNumber,
            UUID scId,
            String scNumber,
            String disposition,
            Instant decidedAt) {
    }
}
