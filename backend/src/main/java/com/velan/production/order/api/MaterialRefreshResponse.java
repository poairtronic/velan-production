package com.velan.production.order.api;

import java.util.UUID;

public record MaterialRefreshResponse(
        UUID scId,
        String scNumber,
        int evaluatedItems,
        int updatedProducts,
        int unblockedPieces) {
}
