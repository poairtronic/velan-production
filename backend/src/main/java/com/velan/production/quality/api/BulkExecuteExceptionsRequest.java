package com.velan.production.quality.api;

import com.velan.production.quality.api.domain.ExecutionType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record BulkExecuteExceptionsRequest(
        @NotEmpty @Size(min = 1, max = 150) @Valid List<ExceptionRef> exceptions,
        @NotNull ExecutionType executionType,
        UUID targetSnapshotStepId,
        UUID extraOperationId,
        String instructions,
        @Valid List<DynamicLimitInput> dynamicLimits) {

    public record ExceptionRef(
            @NotNull UUID exceptionId,
            Long expectedVersion) {
    }
}
