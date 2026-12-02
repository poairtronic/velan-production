package com.velan.production.order.internal.domain;

/**
 * Intake worker cycle mode derived from {@code rm_sync_cursors}.
 */
public enum CycleMode {
    BASELINE,
    AWAIT_FULL_POLL,
    POST_BASELINE
}
