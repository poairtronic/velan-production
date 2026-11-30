package com.velan.production.iam.api;

import com.velan.production.iam.api.domain.ModuleTargetState;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ModuleAccessUpdateRequest(
        @NotNull(message = "Module state is required")
        ModuleTargetState state,
        @NotBlank(message = "Reason is required")
        @Size(max = 255, message = "Reason must not exceed 255 characters")
        String reason) {
}
