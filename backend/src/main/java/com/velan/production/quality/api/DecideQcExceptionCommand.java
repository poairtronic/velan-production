package com.velan.production.quality.api;

import com.velan.production.quality.api.domain.PmDispositionType;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record DecideQcExceptionCommand(
        @NotNull UUID exceptionId,
        @NotNull PmDispositionType disposition,
        String reason,
        Long expectedVersion) {
}
