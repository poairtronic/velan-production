package com.velan.production.iam.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record DepartmentUpsertRequest(
        @NotBlank(message = "Department code is required")
        @Size(max = 64, message = "Department code must not exceed 64 characters")
        String code,
        @NotBlank(message = "Department name is required")
        @Size(max = 150, message = "Department name must not exceed 150 characters")
        String name) {
}
