package com.velan.production.quality.api;

import com.velan.production.quality.api.domain.ExecutionType;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record ExceptionExecutionCommand(
        UUID exceptionId,
        ExecutionType executionType,
        UUID targetSnapshotStepId,
        UUID extraOperationId,
        String instructions,
        Long expectedVersion,
        List<DynamicLimitInput> dynamicLimits) {

    public ExceptionExecutionCommand(
            UUID exceptionId,
            ExecutionType executionType,
            UUID targetSnapshotStepId,
            UUID extraOperationId,
            String instructions,
            Long expectedVersion) {
        this(exceptionId, executionType, targetSnapshotStepId, extraOperationId, instructions, expectedVersion, List.of());
    }

    public ExceptionExecutionCommand {
        Objects.requireNonNull(exceptionId, "exceptionId must not be null");
        Objects.requireNonNull(executionType, "executionType must not be null");
        if (executionType == ExecutionType.RETURN && targetSnapshotStepId == null) {
            throw new IllegalArgumentException("targetSnapshotStepId is required for RETURN");
        }
        if (executionType == ExecutionType.EXTRA_PROCESS && extraOperationId == null) {
            throw new IllegalArgumentException("extraOperationId is required for EXTRA_PROCESS");
        }
        dynamicLimits = dynamicLimits == null ? List.of() : List.copyOf(dynamicLimits);
    }
}
