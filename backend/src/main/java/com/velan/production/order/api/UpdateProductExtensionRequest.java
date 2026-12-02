package com.velan.production.order.api;

import jakarta.validation.constraints.NotNull;

public record UpdateProductExtensionRequest(
        @NotNull(message = "isExtension is required")
        Boolean isExtension) {
}
