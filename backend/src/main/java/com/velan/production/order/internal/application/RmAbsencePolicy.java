package com.velan.production.order.internal.application;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Pure absence-window decision for LEGACY RM full-poll deletion detection (Phase 18.5 Q7).
 */
public final class RmAbsencePolicy {

    private RmAbsencePolicy() {
    }

    /**
     * Returns {@code true} when an imported Production SC has not been seen in RM
     * since before {@code fullPollStartedAt - gracePeriod}.
     */
    public static boolean isAbsentBeyondGrace(
            Instant registryLastSeenAt,
            Instant fullPollStartedAt,
            Duration gracePeriod) {
        Objects.requireNonNull(fullPollStartedAt, "fullPollStartedAt must not be null");
        Objects.requireNonNull(gracePeriod, "gracePeriod must not be null");
        if (registryLastSeenAt == null) {
            return true;
        }
        Instant cutoff = fullPollStartedAt.minus(gracePeriod);
        return registryLastSeenAt.isBefore(cutoff);
    }
}
