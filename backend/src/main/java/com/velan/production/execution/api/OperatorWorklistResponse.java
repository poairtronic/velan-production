package com.velan.production.execution.api;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record OperatorWorklistResponse(
        LocalDate priorityDate,
        UUID operatorId,
        int page,
        int size,
        long totalElements,
        int totalPages,
        List<EntrySummary> entries,
        List<PieceOperationItem> items) {

    public record EntrySummary(
            UUID entryId,
            int priorityRank,
            UUID scId,
            String scNumber,
            UUID scProductId,
            String productName,
            UUID snapshotStepId,
            int stepOrder,
            UUID operationId,
            String operationCode,
            String operationName,
            Integer targetQuantity,
            String pmNote,
            long readyCount,
            long openedCount) {
    }

    public record PieceOperationItem(
            UUID pieceOperationId,
            UUID pieceId,
            String serialNumber,
            int serialNo,
            String pieceStatus,
            String operationStatus,
            UUID scId,
            String scNumber,
            UUID scProductId,
            String productName,
            UUID snapshotStepId,
            int stepOrder,
            UUID operationId,
            String operationCode,
            String operationName,
            UUID entryId,
            int priorityRank,
            long version) {
    }
}
