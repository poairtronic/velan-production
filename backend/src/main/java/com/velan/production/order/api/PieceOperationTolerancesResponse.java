package com.velan.production.order.api;

import java.util.List;
import java.util.UUID;

public record PieceOperationTolerancesResponse(
        UUID pieceOperationId,
        UUID pieceId,
        String serialNumber,
        UUID scProductId,
        int stepOrder,
        String operationCode,
        String operationName,
        List<ToleranceParameterResponse> parameters) {
}
