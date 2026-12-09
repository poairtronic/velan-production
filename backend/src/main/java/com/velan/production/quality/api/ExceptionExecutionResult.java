package com.velan.production.quality.api;

import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record ExceptionExecutionResult(
        UUID exceptionId,
        UUID pieceId,
        ExecutionType executionType,
        QcExceptionStatus status,
        UUID targetSnapshotStepId,
        UUID extraStepId,
        UUID createdPieceOperationId,
        UUID replacementPieceId,
        UUID executedBy,
        Instant executedAt,
        long version) {

    public ExceptionExecutionResult(
            UUID exceptionId,
            UUID pieceId,
            ExecutionType executionType,
            QcExceptionStatus status,
            UUID targetSnapshotStepId,
            UUID extraStepId,
            UUID createdPieceOperationId,
            UUID executedBy,
            Instant executedAt,
            long version) {
        this(
                exceptionId,
                pieceId,
                executionType,
                status,
                targetSnapshotStepId,
                extraStepId,
                createdPieceOperationId,
                null,
                executedBy,
                executedAt,
                version);
    }

    public ExceptionExecutionResult {
        Objects.requireNonNull(exceptionId, "exceptionId must not be null");
        Objects.requireNonNull(pieceId, "pieceId must not be null");
        Objects.requireNonNull(executionType, "executionType must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(executedBy, "executedBy must not be null");
        Objects.requireNonNull(executedAt, "executedAt must not be null");
    }
}
