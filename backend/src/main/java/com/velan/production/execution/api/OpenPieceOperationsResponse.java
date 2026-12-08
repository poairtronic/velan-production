package com.velan.production.execution.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OpenPieceOperationsResponse(
        UUID entryId,
        UUID scId,
        UUID scProductId,
        UUID snapshotStepId,
        UUID operationId,
        UUID machineId,
        int openedCount,
        int alreadyOpenedCount,
        List<OpenedPieceOperationItem> items) {

    public record OpenedPieceOperationItem(
            UUID pieceOperationId,
            UUID pieceId,
            String serialNumber,
            String status,
            UUID machineId,
            Instant startedAt,
            UUID startedBy,
            long version) {
    }
}
