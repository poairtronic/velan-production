package com.velan.production.order.api;

import java.util.List;
import java.util.UUID;

public record MaterialOverrideResponse(
        UUID scId,
        String rmItemId,
        String status,
        String source,
        int unblockedPieces,
        int revertedPieces,
        List<AffectedProductSummary> affectedProducts) {

    public record AffectedProductSummary(
            UUID scProductId,
            String productName,
            String setHalf) {
    }
}
