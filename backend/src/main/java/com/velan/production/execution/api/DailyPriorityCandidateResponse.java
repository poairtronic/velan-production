package com.velan.production.execution.api;

import java.util.UUID;

public record DailyPriorityCandidateResponse(
        UUID scId,
        String scNumber,
        UUID scProductId,
        String productName,
        int productQuantity,
        UUID snapshotStepId,
        int stepOrder,
        UUID operationId,
        String operationCode,
        String operationName,
        String operationKind,
        UUID sectionId,
        long readyPieceCount,
        long startedPieceCount,
        long availableCount,
        boolean addable,
        String blockedReason,
        boolean alreadyPrioritized) {
}
