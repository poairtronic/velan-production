package com.velan.production.order.internal.domain;

/**
 * Outcome of processing one Size Card inbox event inside {@code RmScIntakeService}.
 */
public enum SingleScOutcome {
    CREATED,
    ALREADY_IMPORTED,
    FLAGGED,
    RETRY_SCHEDULED,
    FAILED_TERMINAL
}
