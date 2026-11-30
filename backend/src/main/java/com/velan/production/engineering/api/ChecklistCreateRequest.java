package com.velan.production.engineering.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChecklistCreateRequest(
        @NotBlank(message = "Checklist code is required")
        @Size(max = 64, message = "Checklist code must not exceed 64 characters")
        String code,
        @NotBlank(message = "Checklist name is required")
        @Size(max = 150, message = "Checklist name must not exceed 150 characters")
        String name,
        @Size(max = 500, message = "Description must not exceed 500 characters")
        String description) {
}
