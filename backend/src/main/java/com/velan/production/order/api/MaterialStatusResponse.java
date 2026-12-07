package com.velan.production.order.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record MaterialStatusResponse(
        UUID scId,
        String scNumber,
        String scStatus,
        List<ProductMaterialStatus> products) {

    public record ProductMaterialStatus(
            UUID scProductId,
            String productName,
            int quantity,
            String rmItemId,
            String setHalf,
            String status,
            String source,
            BigDecimal issuedQty,
            BigDecimal requestedQty,
            String rmIssueRef,
            Instant issuedAt,
            Instant lastCheckedAt,
            UUID overrideBy,
            String overrideByName,
            String overrideReason,
            UUID revokedBy,
            String revokedByName,
            String revokedReason,
            Instant revokedAt,
            boolean rmShowsLess,
            int piecesAwaitingMaterial,
            int piecesInProduction) {
    }
}
