package com.velan.production.quality.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Inbound port for Phases 34/35 to unlock RM-tracked vendor piece operations for internal QC
 * once vendor return is recorded as {@code RECEIVED} or {@code PARTIAL} (BR-041, BR-065).
 */
public interface VendorReturnQcPort {

    VendorReturnQcResult markReturned(
            List<UUID> pieceOperationIds,
            String source,
            UUID actorId,
            Instant occurredAt);
}
