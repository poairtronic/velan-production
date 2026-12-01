package com.velan.production.order.api;

import com.velan.production.order.internal.domain.ScStatus;
import java.util.List;
import java.util.UUID;

public record SizeCardStartReadinessResponse(
        UUID scId,
        String scNumber,
        ScStatus status,
        boolean ready,
        List<String> headerReasons,
        List<ProductStartReadiness> products) {

    public record ProductStartReadiness(
            UUID scProductId,
            UUID productId,
            String productName,
            UUID templateId,
            boolean ready,
            List<String> reasons) {
    }
}
