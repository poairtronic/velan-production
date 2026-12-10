package com.velan.production.quality.api;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Domain event published after commit when one or more EXTRA_PROCESS dispositions are executed.
 */
public record ExtraProcessExecutedEvent(
        List<UUID> exceptionIds,
        UUID scId,
        UUID executedBy,
        Instant executedAt) {

    public ExtraProcessExecutedEvent {
        Objects.requireNonNull(exceptionIds, "exceptionIds must not be null");
        if (exceptionIds.isEmpty()) {
            throw new IllegalArgumentException("exceptionIds must not be empty");
        }
        exceptionIds = List.copyOf(exceptionIds);
        Objects.requireNonNull(executedBy, "executedBy must not be null");
        Objects.requireNonNull(executedAt, "executedAt must not be null");
    }
}
