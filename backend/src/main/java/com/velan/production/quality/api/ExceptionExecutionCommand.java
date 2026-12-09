package com.velan.production.quality.api;

import com.velan.production.quality.api.domain.ExecutionType;
import java.util.Objects;
import java.util.UUID;

public record ExceptionExecutionCommand(
        UUID exceptionId,
        ExecutionType executionType,
        UUID targetSnapshotStepId,
        UUID extraOperationId,
        String instructions,
        Long expectedVersion) {

    public ExceptionExecutionCommand {
        Objects.requireNonNull(exceptionId, "exceptionId must not be null");
        Objects.requireNonNull(executionType, "executionType must not be null");
        if (executionType == ExecutionType.RETURN && targetSnapshotStepId == null) {
            throw new IllegalArgumentException("targetSnapshotStepId is required for RETURN");
        }
        if (executionType == ExecutionType.EXTRA_PROCESS && extraOperationId == null) {
            throw new IllegalArgumentException("extraOperationId is required for EXTRA_PROCESS");
        }
    }
}
