package com.velan.production.order.api;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record SelectProductTemplateRequest(
        @NotNull(message = "templateId is required")
        UUID templateId,
        @NotNull(message = "version is required")
        Long version) {
}
