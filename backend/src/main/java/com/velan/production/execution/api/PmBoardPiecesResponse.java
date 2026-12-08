package com.velan.production.execution.api;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record PmBoardPiecesResponse(
        LocalDate date,
        UUID sectionId,
        UUID operationId,
        String status,
        int page,
        int size,
        long totalElements,
        int totalPages,
        List<BoardPieceItem> items) {

    public record BoardPieceItem(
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
            UUID sectionId,
            UUID assignedOperatorId,
            String assignedOperatorName,
            boolean assigneeInactive,
            Integer priorityRank,
            long version) {
    }
}
