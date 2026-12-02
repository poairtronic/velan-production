package com.velan.production.order.api;

import java.time.Instant;
import java.util.UUID;

public record ProductExtensionResponse(
        UUID id,
        String name,
        boolean active,
        boolean isExtension,
        Instant updatedAt) {
}
