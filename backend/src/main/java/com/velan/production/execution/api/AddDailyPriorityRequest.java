package com.velan.production.execution.api;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.UUID;

public record AddDailyPriorityRequest(
        @NotNull(message = "scProductId is required")
        UUID scProductId,
        @NotNull(message = "snapshotStepId is required")
        UUID snapshotStepId,
        @NotNull(message = "operatorId is required")
        UUID operatorId,
        @NotNull(message = "priorityDate is required")
        LocalDate priorityDate,
        @Min(value = 1, message = "priorityRank must be >= 1")
        Integer priorityRank,
        @Min(value = 1, message = "targetQuantity must be >= 1")
        Integer targetQuantity,
        @Size(max = 200, message = "pmNote must be at most 200 characters")
        String pmNote) {
}
