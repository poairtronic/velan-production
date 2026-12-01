package com.velan.production.order.api;

import java.util.UUID;

public record ProductResolveResponse(
        boolean found,
        UUID id,
        String name,
        boolean active,
        String normalizedName) {
}
