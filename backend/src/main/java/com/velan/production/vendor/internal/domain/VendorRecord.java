package com.velan.production.vendor.internal.domain;

import java.time.Instant;
import java.util.UUID;

public record VendorRecord(
        UUID id,
        String code,
        String name,
        boolean active,
        long usageCount,
        Instant createdAt,
        Instant updatedAt) {
}
