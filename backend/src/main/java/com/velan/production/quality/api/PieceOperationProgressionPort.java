package com.velan.production.quality.api;

import java.util.List;
import java.util.UUID;

/**
 * Exposes QC-pass next-operation readiness and piece-completion queries across module boundaries
 * so Phase 33 operation controls reuse the exact Phase 26/27/32 progression rules without duplicating SQL.
 */
public interface PieceOperationProgressionPort {

    record NextOperationCandidate(
            UUID pieceId,
            UUID nextPieceOperationId,
            UUID nextSnapshotStepId,
            int nextStepOrder,
            String nextOperationKind
    ) {
    }

    List<NextOperationCandidate> findNextPendingOperationsForPieces(List<UUID> pieceIds);

    List<UUID> findPiecesWithUnresolvedOperations(List<UUID> pieceIds, List<UUID> excludePieceOperationIds);

    int markPieceOperationsReady(List<UUID> pieceOperationIds);
}
