package com.velan.production.iam.api;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record UpdateUserSectionsRequest(
        @NotNull(message = "Section IDs list is required")
        List<UUID> sectionIds,
        @Size(max = 255, message = "Reason must not exceed 255 characters")
        String reason) {
}
