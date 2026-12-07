package com.velan.production.order.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public record SizeCardPiecesSummaryResponse(
        UUID scId,
        List<ProductPiecesSummary> products) {

    public record ProductPiecesSummary(
            UUID scProductId,
            String productName,
            int quantity,
            Map<String, Integer> piecesByStatus,
            Map<String, Integer> operationsByStatus) {
    }
}
