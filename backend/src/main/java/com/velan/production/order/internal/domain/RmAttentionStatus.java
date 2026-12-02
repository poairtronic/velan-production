package com.velan.production.order.internal.domain;

/**
 * Lifecycle state of an {@code rm_intake_attention} queue entry.
 */
public enum RmAttentionStatus {
    OPEN,
    RESOLVED,
    DISMISSED
}
