package com.velan.production.quality.api;

import java.util.List;
import java.util.UUID;

public record ReleaseQcPieceOperationsResponse(
        UUID scId,
        UUID scProductId,
        UUID snapshotStepId,
        UUID operationId,
        UUID sectionId,
        int releasedCount,
        List<ReleasedQcPieceOperationItem> items) {

    public record ReleasedQcPieceOperationItem(
            UUID pieceOperationId,
            UUID pieceId,
            String serialNumber,
            String status,
            UUID releasedFromUserId,
            long version) {
    }
}
