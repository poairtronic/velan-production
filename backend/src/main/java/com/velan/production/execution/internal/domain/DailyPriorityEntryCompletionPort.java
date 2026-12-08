package com.velan.production.execution.internal.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * Port for marking daily_priority_entries DONE once all piece operations have
 * submitted operator values AND passed QC (Q25-9 Option A).
 */
public interface DailyPriorityEntryCompletionPort {

    int markDoneIfCompleted(UUID scProductId, UUID snapshotStepId, UUID actorId, Instant now);
}
