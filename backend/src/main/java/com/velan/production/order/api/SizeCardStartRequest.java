package com.velan.production.order.api;

import jakarta.validation.constraints.NotNull;

public record SizeCardStartRequest(
        @NotNull(message = "version is required")
        Long version) {
}
