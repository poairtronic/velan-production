package com.velan.production.notification.api.domain;

public enum MailOutcome {
    SENT,
    RETRYABLE_FAILURE,
    PERMANENT_FAILURE,
    AMBIGUOUS
}
