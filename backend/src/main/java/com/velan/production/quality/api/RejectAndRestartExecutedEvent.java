package com.velan.production.quality.api;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Domain event published on REJECT_AND_RESTART execution and consumed after commit by Phase 31.
 */
public record RejectAndRestartExecutedEvent(
        UUID exceptionId,
        UUID pieceId,
        UUID replacementPieceId,
        UUID scId,
        UUID scProductId,
        UUID snapshotStepId,
        UUID actor,
        Instant occurredAt) {

    public RejectAndRestartExecutedEvent {
        Objects.requireNonNull(exceptionId, "exceptionId must not be null");
        Objects.requireNonNull(pieceId, "pieceId must not be null");
        Objects.requireNonNull(replacementPieceId, "replacementPieceId must not be null");
        Objects.requireNonNull(scId, "scId must not be null");
        Objects.requireNonNull(scProductId, "scProductId must not be null");
        Objects.requireNonNull(snapshotStepId, "snapshotStepId must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
    }
}
