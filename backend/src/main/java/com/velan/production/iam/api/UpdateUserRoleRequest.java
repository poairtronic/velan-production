package com.velan.production.iam.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateUserRoleRequest(
        @NotBlank(message = "Role is required")
        String role,
        @Size(max = 255, message = "Reason must not exceed 255 characters")
        String reason) {
}
