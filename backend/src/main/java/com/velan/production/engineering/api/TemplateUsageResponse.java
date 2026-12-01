package com.velan.production.engineering.api;

import com.velan.production.shared.persistence.PageQuery;
import java.util.Map;
import java.util.UUID;

public record TemplateUsageResponse(
        UUID templateId,
        long totalUsageCount,
        Map<String, Long> countsByScStatus,
        PageQuery.PageResult<Item> products) {

    public record Item(
            UUID scId,
            String scNumber,
            String scStatus,
            UUID scProductId,
            UUID productId,
            String productName,
            int quantity) {
    }
}
