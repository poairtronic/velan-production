package com.velan.production.notification.api.domain;

public enum EmailOutboxStatus {
    PENDING,
    IN_FLIGHT,
    SENT,
    RETRYABLE_FAILURE,
    DEAD_LETTER,
    AMBIGUOUS
}
