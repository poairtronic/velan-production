package com.velan.production.execution.api;

import java.util.List;
import java.util.UUID;

/**
 * Cross-module port for auto-closing ACTIVE daily priority entries when a Size Card is cancelled
 * or material is revoked (T03R). Implementations must run inside the caller's active transaction.
 */
public interface DailyPriorityAutoClosePort {

    int closeForSizeCardCancel(UUID scId, UUID actingUserId, String correlationId);

    int closeForMaterialRevoke(List<UUID> scProductIds, UUID actingUserId, String correlationId);
}
