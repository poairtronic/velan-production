package com.velan.production.order.api;

import jakarta.validation.constraints.NotBlank;

public record RmRevisionActionRequest(
        @NotBlank(message = "note is required")
        String note) {
}
