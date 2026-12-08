package com.velan.production.quality.internal.domain;

/**
 * Server-derived QC submission outcome for a piece operation (Q26-3, Q26-7, Q26-8).
 */
public enum QcSubmissionOutcome {
    PASSED,
    FAILED,
    INCOMPLETE
}
