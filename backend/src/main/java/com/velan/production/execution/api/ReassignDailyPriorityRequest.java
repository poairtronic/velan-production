package com.velan.production.execution.api;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record ReassignDailyPriorityRequest(
        @NotNull(message = "newOperatorId is required")
        UUID newOperatorId,
        @NotBlank(message = "reason is required")
        String reason,
        @Min(value = 0, message = "version must be >= 0")
        long version) {
}
