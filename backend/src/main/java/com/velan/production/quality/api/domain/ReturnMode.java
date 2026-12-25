package com.velan.production.quality.api.domain;

/**
 * A4 return modes for RETURN_TO_EARLIER_OPERATION:
 * - RANGE (a): redo from target through failed op, then continue.
 * - SINGLE_SKIP (b): redo target only; after pass mark failed op RESOLVED_BY_RETURN and go after failed op.
 * - SINGLE_PLUS_FAILED (c): redo target, then redo failed op (leaving intermediate PASSED ops untouched), then continue.
 */
public enum ReturnMode {
    RANGE,
    SINGLE_SKIP,
    SINGLE_PLUS_FAILED
}
