package com.velan.production.execution.api;

import java.util.UUID;

/**
 * Public API port for triggering Phase 36.2 piece production completion evaluation.
 */
public interface PieceCompletionPort {

    void evaluateAndCompleteIfEligible(UUID pieceId, UUID actorId);
}
