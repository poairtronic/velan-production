package com.velan.production.vendor.internal.domain;

import com.velan.production.vendor.api.domain.VendorDcSource;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.time.Instant;
import java.util.UUID;

public record VendorDcTracker(
        UUID id,
        UUID scId,
        UUID scProductId,
        UUID snapshotStepId,
        UUID vendorId,
        String dcNumber,
        int quantitySent,
        int quantityReceived,
        VendorDcStatus status,
        VendorDcSource source,
        String rmDcId,
        String closedReason,
        UUID closedBy,
        Instant closedAt,
        Instant createdAt,
        Instant updatedAt
) {
}
