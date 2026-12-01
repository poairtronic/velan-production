package com.velan.production.order.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ProductTemplateSelectionResponse(
        UUID id,
        UUID scId,
        UUID productId,
        String productName,
        int quantity,
        long version,
        SelectedTemplateSummary selectedTemplate,
        List<ProductSnapshotStepResponse> steps,
        Instant createdAt,
        Instant updatedAt) {
}
