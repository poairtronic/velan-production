package com.velan.production.order.api;

import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record PurchaseOrderDetailResponse(
        UUID id,
        String poNumber,
        IntakeSource source,
        String rmPoRef,
        PurchaseOrderStatus status,
        String cancelReason,
        UUID cancelledBy,
        Instant cancelledAt,
        long sizeCardCount,
        long version,
        UUID createdBy,
        Instant createdAt,
        Instant updatedAt,
        List<SizeCardSummaryResponse> sizeCards) {
}
