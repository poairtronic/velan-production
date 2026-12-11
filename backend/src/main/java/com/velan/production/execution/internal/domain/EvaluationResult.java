package com.velan.production.execution.internal.domain;

public enum EvaluationResult {
    COMPLETED,
    ALREADY_COMPLETED,
    PIECE_NOT_FOUND,
    INELIGIBLE_STATUS,
    NO_REQUIRED_OPERATIONS,
    PENDING_OPERATIONS,
    OPEN_QC_EXCEPTIONS,
    OPEN_VENDOR_PROCESSING,
    CONCURRENT_MODIFICATION
}
