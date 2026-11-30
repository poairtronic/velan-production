package com.velan.production.iam.api;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record StatusUpdateRequest(
        @NotNull(message = "Active status is required")
        Boolean active,
        @Size(max = 255, message = "Reason must not exceed 255 characters")
        String reason) {
}
