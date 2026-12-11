package com.velan.production.execution.internal.application;

import java.util.Optional;
import java.util.UUID;

/**
 * Persistence port for evaluating and transitioning a piece to COMPLETED.
 */
public interface PieceCompletionRepository {

    Optional<PieceSnapshot> findAndLockPiece(UUID pieceId);

    OperationSummary summarizeOperations(UUID pieceId);

    boolean hasOpenQcExceptions(UUID pieceId);

    boolean hasOpenVendorTrackers(UUID pieceId);

    boolean markPieceCompleted(UUID pieceId, long expectedVersion);

    void recordCompletionEvent(UUID scId, UUID pieceId, String fromStatus, UUID actorId, String note);

    record PieceSnapshot(UUID id, UUID scId, String status, long version) {}

    record OperationSummary(long totalRequired, long acceptedTerminal) {}
}
