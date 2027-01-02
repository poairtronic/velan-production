package com.velan.production.integration.api;

import com.velan.production.integration.api.RmScContractDtos.RmScContractTombstone;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Domain event published after {@link com.velan.production.integration.internal.application.RmSyncService}
 * successfully completes an {@code SC} poll and releases the polling lock.
 */
public record RmScPollCompletedEvent(
        Instant pollStartedAt,
        Instant completedAt,
        boolean fullSnapshot,
        List<String> seenRmScIds,
        List<RmScContractTombstone> tombstones,
        List<AutoImportFailure> failureSink) {

    public record AutoImportFailure(String rmScId, String scNumber, String reason) {
    }

    public RmScPollCompletedEvent {
        Objects.requireNonNull(pollStartedAt, "pollStartedAt must not be null");
        Objects.requireNonNull(completedAt, "completedAt must not be null");
        seenRmScIds = seenRmScIds == null ? List.of() : List.copyOf(seenRmScIds);
        tombstones = tombstones == null ? List.of() : List.copyOf(tombstones);
    }

    public RmScPollCompletedEvent(
            Instant pollStartedAt,
            Instant completedAt,
            boolean fullSnapshot,
            List<String> seenRmScIds,
            List<RmScContractTombstone> tombstones) {
        this(pollStartedAt, completedAt, fullSnapshot, seenRmScIds, tombstones, null);
    }

    public RmScPollCompletedEvent(Instant completedAt, boolean fullSnapshot) {
        this(completedAt, completedAt, fullSnapshot, List.of(), List.of(), null);
    }
}
