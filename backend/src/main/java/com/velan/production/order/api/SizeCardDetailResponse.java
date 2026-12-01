package com.velan.production.order.api;

import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.ScStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record SizeCardDetailResponse(
        UUID id,
        String scNumber,
        UUID poId,
        String poNumber,
        IntakeSource source,
        ScStatus status,
        String rmScRef,
        String cancelReason,
        UUID cancelledBy,
        Instant cancelledAt,
        long version,
        UUID createdBy,
        Instant createdAt,
        Instant updatedAt,
        List<SizeCardProductResponse> products) {
}
