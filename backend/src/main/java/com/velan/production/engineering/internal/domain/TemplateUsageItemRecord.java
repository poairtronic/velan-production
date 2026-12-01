package com.velan.production.engineering.internal.domain;

import java.util.UUID;

public record TemplateUsageItemRecord(
        UUID scId,
        String scNumber,
        String scStatus,
        UUID scProductId,
        UUID productId,
        String productName,
        int quantity) {
}
