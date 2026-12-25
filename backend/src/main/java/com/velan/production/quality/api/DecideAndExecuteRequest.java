package com.velan.production.quality.api;

import com.velan.production.quality.api.domain.PmDispositionType;
import com.velan.production.quality.api.domain.ReturnMode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record DecideAndExecuteRequest(
        @NotEmpty @Size(min = 1, max = 150) @Valid List<ExceptionRef> exceptions,
        @NotNull PmDispositionType action,
        String reason,
        UUID extraOperationId,
        List<CustomToleranceRowInput> customToleranceRows,
        UUID targetSnapshotStepId,
        ReturnMode returnMode) {

    public record ExceptionRef(
            @NotNull UUID exceptionId,
            Long expectedVersion) {
    }
}
