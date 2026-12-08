package com.velan.production.execution.api;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record RemoveDailyPriorityRequest(
        @NotBlank(message = "reason is required")
        String reason,
        @Min(value = 0, message = "version must be >= 0")
        long version) {
}
