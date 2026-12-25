package com.velan.production.execution.internal.domain;

public enum PieceOperationStatus {
    PENDING,
    WAITING,
    READY,
    OPENED,
    QC_PENDING,
    QC_IN_PROGRESS,
    PASSED,
    FAILED,
    CONCESSION_ACCEPTED,
    BYPASSED,
    CANCELLED,
    SUPERSEDED,
    RESOLVED_BY_EXTRA,
    RESOLVED_BY_RETURN
}
