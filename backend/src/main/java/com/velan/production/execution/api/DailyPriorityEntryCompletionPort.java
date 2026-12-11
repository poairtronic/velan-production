package com.velan.production.execution.api;

import java.time.Instant;
import java.util.Collection;
import java.util.UUID;

/**
 * Port for marking daily_priority_entries DONE once all piece operations have
 * submitted operator values AND passed QC (Q25-9 Option A).
 */
public interface DailyPriorityEntryCompletionPort {

    record ProductStepKey(UUID scProductId, UUID snapshotStepId) {
    }

    int markDoneIfCompleted(UUID scProductId, UUID snapshotStepId, UUID actorId, Instant now);

    default int markDoneIfCompletedBatch(Collection<ProductStepKey> pairs, UUID actorId, Instant now) {
        if (pairs == null || pairs.isEmpty()) {
            return 0;
        }
        int total = 0;
        for (ProductStepKey pair : pairs) {
            total += markDoneIfCompleted(pair.scProductId(), pair.snapshotStepId(), actorId, now);
        }
        return total;
    }
}
