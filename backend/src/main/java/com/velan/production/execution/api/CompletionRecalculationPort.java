package com.velan.production.execution.api;

import java.util.Collection;
import java.util.UUID;

/**
 * Single Option B completion entry point (Phase 36.13).
 * Set-based for 1-150 pieces; runs in caller's transaction.
 */
public interface CompletionRecalculationPort {

    void recalculateForPieces(Collection<UUID> pieceIds, UUID actorId);

    void recalculateForSizeCards(Collection<UUID> scIds, UUID actorId);
}
