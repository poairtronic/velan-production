package com.velan.production.execution.internal.domain;

/**
 * Lifecycle status of a PM daily priority entry ({@code daily_priority_entries.status}).
 */
public enum DailyPriorityStatus {
    ACTIVE,
    DONE,
    REMOVED,
    AUTO_CLOSED
}
