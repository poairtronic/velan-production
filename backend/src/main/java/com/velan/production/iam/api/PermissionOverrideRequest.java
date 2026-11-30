package com.velan.production.iam.api;

import com.velan.production.iam.internal.domain.PermissionEffect;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record PermissionOverrideRequest(
        @NotNull(message = "Override effect is required")
        PermissionEffect effect,
        @NotBlank(message = "Reason is required")
        @Size(max = 255, message = "Reason must not exceed 255 characters")
        String reason) {
}
