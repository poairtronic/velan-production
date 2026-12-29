package com.velan.production.quality.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface VendorQcFinalizerPort {

    void finalizeApprovedPieceVerdicts(List<FinalizedPieceVerdict> verdicts, UUID actorId, Instant now);

    default void finalizeApprovedPieceVerdicts(
            List<FinalizedPieceVerdict> verdicts, UUID actorId, Instant now, boolean createExceptions) {
        finalizeApprovedPieceVerdicts(verdicts, actorId, now);
    }

    void reopenForReinspection(List<UUID> pieceOperationIds, UUID actorId, Instant now);

    record FinalizedPieceVerdict(
            UUID pieceOperationId,
            UUID pieceId,
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            String serialNumber,
            String fromOpStatus,
            String fromPieceStatus,
            String verdict,
            String remark) {
    }
}
