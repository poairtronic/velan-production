package com.velan.production.quality.api;

import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.ReturnMode;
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
        List<DynamicLimitInput> dynamicLimits,
        List<CustomToleranceRowInput> customToleranceRows,
        ReturnMode returnMode) {

    public ExceptionExecutionCommand(
            UUID exceptionId,
            ExecutionType executionType,
            UUID targetSnapshotStepId,
            UUID extraOperationId,
            String instructions,
            Long expectedVersion,
            List<DynamicLimitInput> dynamicLimits) {
        this(exceptionId, executionType, targetSnapshotStepId, extraOperationId, instructions,
                expectedVersion, dynamicLimits, List.of(), null);
    }

    public ExceptionExecutionCommand(
            UUID exceptionId,
            ExecutionType executionType,
            UUID targetSnapshotStepId,
            UUID extraOperationId,
            String instructions,
            Long expectedVersion) {
        this(exceptionId, executionType, targetSnapshotStepId, extraOperationId, instructions,
                expectedVersion, List.of(), List.of(), null);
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
        customToleranceRows = customToleranceRows == null ? List.of() : List.copyOf(customToleranceRows);
    }
}
