package com.velan.production.engineering.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChecklistUpdateRequest(
        @NotBlank(message = "Checklist name is required")
        @Size(max = 150, message = "Checklist name must not exceed 150 characters")
        String name,
        @Size(max = 500, message = "Description must not exceed 500 characters")
        String description) {
}
