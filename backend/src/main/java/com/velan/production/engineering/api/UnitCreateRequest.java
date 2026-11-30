package com.velan.production.engineering.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UnitCreateRequest(
        @NotBlank(message = "Unit code is required")
        @Size(max = 32, message = "Unit code must not exceed 32 characters")
        String code,
        @NotBlank(message = "Unit name is required")
        @Size(max = 150, message = "Unit name must not exceed 150 characters")
        String name) {
}
