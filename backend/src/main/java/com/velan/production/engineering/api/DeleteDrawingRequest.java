package com.velan.production.engineering.api;

import jakarta.validation.constraints.NotBlank;

public record DeleteDrawingRequest(
        @NotBlank(message = "Delete reason is required") String reason) {
}
