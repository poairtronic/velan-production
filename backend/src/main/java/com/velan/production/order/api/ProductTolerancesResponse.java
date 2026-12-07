package com.velan.production.order.api;

import java.util.List;
import java.util.UUID;

public record ProductTolerancesResponse(
        UUID scProductId,
        String productName,
        int quantity,
        String designStatus,
        int missingDynamicCount,
        List<StepTolerances> steps) {

    public record StepTolerances(
            int stepOrder,
            String nodeType,
            String operationCode,
            String operationName,
            List<ToleranceParameterResponse> parameters) {
    }
}
