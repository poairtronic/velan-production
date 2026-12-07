package com.velan.production.engineering.internal.domain;

import java.util.List;
import java.util.UUID;

public record InProgressProductSnapshot(
        UUID scId,
        String scNumber,
        UUID scProductId,
        UUID productId,
        String productName,
        List<ProductOpStep> operationSteps,
        boolean hasPieces) {

    public InProgressProductSnapshot(
            UUID scId,
            String scNumber,
            UUID scProductId,
            UUID productId,
            String productName,
            List<ProductOpStep> operationSteps) {
        this(scId, scNumber, scProductId, productId, productName, operationSteps, false);
    }

    public record ProductOpStep(
            UUID snapshotStepId,
            int stepOrder,
            int operationOrdinal,
            UUID operationId,
            String operationCode,
            boolean started) {
    }
}
