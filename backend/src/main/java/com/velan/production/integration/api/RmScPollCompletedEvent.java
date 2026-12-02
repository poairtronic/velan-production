package com.velan.production.integration.api;

import java.time.Instant;
import java.util.Objects;

/**
 * Domain event published after {@link com.velan.production.integration.internal.application.RmSyncService}
 * successfully completes an {@code SC} poll and releases the polling lock.
 */
public record RmScPollCompletedEvent(
        Instant completedAt,
        boolean fullSnapshot) {

    public RmScPollCompletedEvent {
        Objects.requireNonNull(completedAt, "completedAt must not be null");
    }
}
