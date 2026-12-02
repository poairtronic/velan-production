package com.velan.production.order.internal.domain;

/**
 * Execution outcome of a single {@code RmScIntakeWorker} run.
 */
public enum WorkerRunOutcome {
    COMPLETED,
    SKIPPED_DISABLED,
    SKIPPED_ALREADY_RUNNING
}
