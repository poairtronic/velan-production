package com.velan.production.qcexception.internal.domain;

public enum EcrSyncStatus {
    PENDING,
    SENT,
    DEAD_LETTER,
    AMBIGUOUS_TIMEOUT,
    RESOLVED_MANUALLY
}
