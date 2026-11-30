package com.velan.production.execution.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record MachineCreateRequest(
        @NotBlank(message = "Machine code is required")
        @Size(max = 64, message = "Machine code must not exceed 64 characters")
        String code,
        @NotBlank(message = "Machine name is required")
        @Size(max = 150, message = "Machine name must not exceed 150 characters")
        String name,
        @NotNull(message = "sectionId is required")
        UUID sectionId) {
}
