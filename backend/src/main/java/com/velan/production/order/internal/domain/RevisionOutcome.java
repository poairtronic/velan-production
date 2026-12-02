package com.velan.production.order.internal.domain;

/**
 * Outcome of applying or proposing an RM Size Card revision.
 */
public enum RevisionOutcome {
    APPLIED,
    PARTIAL_APPLIED,
    PROPOSED,
    HEADER_ONLY,
    NO_OP
}
