package com.velan.production.order.api;

import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.ScStatus;
import java.time.Instant;
import java.util.UUID;

public record SizeCardSummaryResponse(
        UUID id,
        String scNumber,
        UUID poId,
        String poNumber,
        IntakeSource source,
        ScStatus status,
        long productCount,
        long version,
        UUID createdBy,
        Instant createdAt,
        Instant updatedAt) {
}
