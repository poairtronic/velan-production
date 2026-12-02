package com.velan.production.order.internal.domain;

/**
 * Disposition classification for each change computed by {@code RmScDiff} per Po's Q5/Q6/Q9 decisions.
 */
public enum RmDiffClassification {
    SAFE,
    NEEDS_PM,
    POST_START_PROPOSAL
}
