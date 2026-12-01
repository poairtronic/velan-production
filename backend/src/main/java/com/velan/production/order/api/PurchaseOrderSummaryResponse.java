package com.velan.production.order.api;

import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import java.time.Instant;
import java.util.UUID;

public record PurchaseOrderSummaryResponse(
        UUID id,
        String poNumber,
        IntakeSource source,
        PurchaseOrderStatus status,
        long sizeCardCount,
        long version,
        UUID createdBy,
        Instant createdAt,
        Instant updatedAt) {
}
