package com.velan.production.order.api;

import java.util.UUID;

public record PieceSummaryResponse(
        UUID pieceId,
        int serialNo,
        String serialNumber,
        String status,
        boolean isReplacement,
        int completedOperations,
        int totalOperations,
        CurrentOperationSummary currentOperation) {

    public record CurrentOperationSummary(
            int stepOrder,
            String operationCode,
            String operationName,
            String status) {
    }
}
