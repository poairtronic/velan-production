package com.velan.production.order.api;

import java.time.Instant;
import java.util.UUID;

public record SizeCardProductResponse(
        UUID id,
        UUID scId,
        UUID productId,
        String productName,
        int quantity,
        long version,
        SelectedTemplateSummary selectedTemplate,
        Instant createdAt,
        Instant updatedAt) {
}
