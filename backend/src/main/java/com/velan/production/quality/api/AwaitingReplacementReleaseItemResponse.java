package com.velan.production.quality.api;

import java.time.Instant;
import java.util.UUID;

public record AwaitingReplacementReleaseItemResponse(
        UUID exceptionId,
        UUID scId,
        String scNumber,
        String poNumber,
        UUID scProductId,
        String productName,
        UUID rejectedPieceId,
        String rejectedSerialNumber,
        UUID replacementPieceId,
        String replacementSerialNumber,
        int lineageDepth,
        Instant executedAt,
        UUID executedBy) {

    public AwaitingReplacementReleaseItemResponse(
            UUID exceptionId,
            UUID scId,
            String scNumber,
            UUID scProductId,
            String productName,
            UUID rejectedPieceId,
            String rejectedSerialNumber,
            UUID replacementPieceId,
            String replacementSerialNumber,
            int lineageDepth,
            Instant executedAt,
            UUID executedBy) {
        this(exceptionId, scId, scNumber, null, scProductId, productName, rejectedPieceId,
                rejectedSerialNumber, replacementPieceId, replacementSerialNumber, lineageDepth,
                executedAt, executedBy);
    }
}
