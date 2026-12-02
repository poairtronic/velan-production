package com.velan.production.order.api;

import jakarta.validation.constraints.NotBlank;

public record RmAttentionNoteRequest(
        @NotBlank(message = "note is required")
        String note) {
}
