package com.velan.production.order.api;

import java.time.Instant;
import java.util.UUID;

/**
 * Domain event published after commit when a Size Card transitions from DRAFT_INTAKE to ACTIVE.
 */
public record SizeCardStarted(
        UUID scId,
        String scNumber,
        UUID startedBy,
        Instant startedAt) {
}
