package com.velan.production.iam.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SectionUpsertRequest(
        @NotBlank(message = "Section code is required")
        @Size(max = 64, message = "Section code must not exceed 64 characters")
        String code,
        @NotBlank(message = "Section name is required")
        @Size(max = 150, message = "Section name must not exceed 150 characters")
        String name) {
}
