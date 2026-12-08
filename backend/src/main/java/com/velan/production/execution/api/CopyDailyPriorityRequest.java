package com.velan.production.execution.api;

import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.UUID;

public record CopyDailyPriorityRequest(
        @NotNull(message = "sourceDate is required")
        LocalDate sourceDate,
        @NotNull(message = "targetDate is required")
        LocalDate targetDate,
        UUID sourceOperatorId,
        UUID targetOperatorId) {
}
