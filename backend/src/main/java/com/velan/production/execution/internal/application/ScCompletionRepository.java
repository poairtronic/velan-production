package com.velan.production.execution.internal.application;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface ScCompletionRepository {

    Optional<ScSummaryRow> findAndLockSummary(UUID scId);

    void insertInitialSummary(UUID scId, String lifecycleStage, int totalSets, int completedSets, int pendingSets, Instant productionCompletedAt);

    boolean updateSummary(UUID scId, String lifecycleStage, int totalSets, int completedSets, int pendingSets, Instant productionCompletedAt, long expectedVersion);

    record ScSummaryRow(
            UUID scId,
            String lifecycleStage,
            int totalSets,
            int completedSets,
            int pendingSets,
            Instant productionCompletedAt,
            long version
    ) {}
}
