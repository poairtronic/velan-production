package com.velan.production.integration.internal.domain;

/**
 * Overall outcome of an {@code RmSyncService.runSync} invocation.
 */
public enum RmSyncOutcome {
    COMPLETED,
    ALREADY_RUNNING,
    SKIPPED_NOT_LIVE
}
