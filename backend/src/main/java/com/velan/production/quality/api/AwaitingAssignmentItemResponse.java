package com.velan.production.quality.api;

import com.velan.production.quality.api.domain.AwaitingAssignmentReasonCode;
import com.velan.production.quality.api.domain.ExecutionType;
import java.time.Instant;
import java.util.UUID;

public record AwaitingAssignmentItemResponse(
        UUID exceptionId,
        UUID scId,
        String scNumber,
        UUID scProductId,
        String productName,
        UUID pieceId,
        String serialNumber,
        UUID pieceOperationId,
        UUID snapshotStepId,
        String operationName,
        ExecutionType executeType,
        AwaitingAssignmentReasonCode reasonCode,
        Instant executedAt,
        UUID executedBy) {
}
