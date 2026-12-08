package com.velan.production.quality.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record SubmitQcPieceOperationsResponse(
        UUID scProductId,
        UUID snapshotStepId,
        int submittedCount,
        int incompleteCount,
        List<SubmittedPieceItem> submittedPieces,
        List<ReviewQcPieceOperationsResponse.IncompletePieceItem> incompletePieces) {

    public record SubmittedPieceItem(
            UUID pieceOperationId,
            UUID pieceId,
            String serialNumber,
            String status,
            String pieceStatus,
            UUID nextReadyPieceOperationId,
            long version,
            Instant qcDecidedAt,
            UUID qcDecidedBy) {
    }
}
