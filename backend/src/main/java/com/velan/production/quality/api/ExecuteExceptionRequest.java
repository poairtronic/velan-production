package com.velan.production.quality.api;

import com.velan.production.quality.api.domain.ExecutionType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

public record ExecuteExceptionRequest(
        @NotNull ExecutionType executionType,
        UUID targetSnapshotStepId,
        UUID extraOperationId,
        String instructions,
        Long expectedVersion,
        @Valid List<DynamicLimitInput> dynamicLimits) {
}
