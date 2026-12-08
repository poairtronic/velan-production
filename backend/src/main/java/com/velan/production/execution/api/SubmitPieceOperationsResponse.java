package com.velan.production.execution.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record SubmitPieceOperationsResponse(
        UUID entryId,
        int submittedCount,
        int incompleteCount,
        List<SubmittedPieceItem> submittedPieces,
        List<ReviewPieceOperationsResponse.IncompletePieceItem> incompletePieces) {

    public record SubmittedPieceItem(
            UUID pieceOperationId,
            UUID pieceId,
            String serialNumber,
            String status,
            long version,
            Instant submittedAt,
            UUID submittedBy) {
    }
}
