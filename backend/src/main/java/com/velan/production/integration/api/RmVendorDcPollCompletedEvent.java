package com.velan.production.integration.api;

import java.time.Instant;
import java.util.Objects;

/**
 * Domain event published after {@link com.velan.production.integration.internal.application.RmSyncService}
 * successfully completes a {@code VENDOR_DC} poll and releases the polling lock.
 */
public record RmVendorDcPollCompletedEvent(
        Instant pollStartedAt,
        Instant completedAt) {

    public RmVendorDcPollCompletedEvent {
        Objects.requireNonNull(pollStartedAt, "pollStartedAt must not be null");
        Objects.requireNonNull(completedAt, "completedAt must not be null");
    }
}
