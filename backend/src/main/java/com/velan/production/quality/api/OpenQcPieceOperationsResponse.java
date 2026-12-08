package com.velan.production.quality.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OpenQcPieceOperationsResponse(
        UUID scId,
        UUID scProductId,
        UUID snapshotStepId,
        UUID operationId,
        UUID sectionId,
        int openedCount,
        int alreadyOpenedCount,
        List<OpenedQcPieceOperationItem> items) {

    public record OpenedQcPieceOperationItem(
            UUID pieceOperationId,
            UUID pieceId,
            String serialNumber,
            String status,
            Instant qcStartedAt,
            UUID qcStartedBy,
            long version) {
    }
}
