package com.velan.production.vendor.api;

import java.time.Instant;
import java.util.UUID;

public record VendorResponse(
        UUID id,
        String code,
        String name,
        boolean active,
        long usageCount,
        Instant createdAt,
        Instant updatedAt) {
}
