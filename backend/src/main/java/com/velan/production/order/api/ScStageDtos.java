package com.velan.production.order.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * DTOs for the SC Stage module under 2. Intake &amp; Orders.
 * PO number is intentionally excluded per user requirement.
 */
public final class ScStageDtos {

    private ScStageDtos() {
    }

    public record ScStagePageResponse(
            List<ScStageRowResponse> items,
            ScStageSummaryResponse summary,
            int page,
            int size,
            long totalElements,
            int totalPages
    ) {
    }

    public record ScStageSummaryResponse(
            long totalLineItems,
            long totalPieces,
            long completedPieces,
            long waitingHallPieces,
            long atQcPieces,
            long inProgressPieces,
            long scheduledPieces,
            long qcFailedPieces,
            long atVendorPieces,
            long draftOrMaterialPieces
    ) {
    }

    public record ScStageRowResponse(
            String rowKey,
            UUID scId,
            String scNumber,
            String scStatus,
            UUID scProductId,
            UUID productId,
            String productName,
            int stageQty,
            int productTotalQty,
            String previousStage,
            String currentStage,
            String stageStatus,
            boolean inWaitingHall,
            boolean isCompleted,
            int stepsCompleted,
            int stepsTotal,
            Instant movedAt,
            Instant earliestMovedAt,
            boolean hasReplacements,
            List<ScStagePieceItem> pieces
    ) {
    }

    public record ScStagePieceItem(
            UUID pieceId,
            String serialNumber,
            String pieceStatus,
            boolean isReplacement,
            Instant movedAt
    ) {
    }

    public record ScProductStageHistoryResponse(
            UUID scId,
            String scNumber,
            UUID scProductId,
            String productName,
            int productTotalQty,
            List<ScStageHistoryStep> steps
    ) {
    }

    public record ScStageHistoryStep(
            int stepOrder,
            String stageName,
            String stageType,
            String operationKind,
            boolean isExtraProcess,
            long waitingHallQty,
            long scheduledQty,
            long inProgressQty,
            long atQcQty,
            long completedQty,
            long failedQty,
            Instant lastMovedAt
    ) {
    }
}
