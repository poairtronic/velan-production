package com.velan.production.quality.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record DecideQcExceptionCommand(
        @NotNull UUID exceptionId,
        @NotNull PmDispositionType disposition,
        @NotBlank String reason,
        Long expectedVersion) {
}
