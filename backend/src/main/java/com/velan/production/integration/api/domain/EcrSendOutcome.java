package com.velan.production.integration.api.domain;

/**
 * Outcome classification of an ECR send attempt for the outbox dispatcher.
 */
public enum EcrSendOutcome {
    SENT,
    RETRYABLE_FAILURE,
    AMBIGUOUS_TIMEOUT,
    FATAL,
    DISABLED
}
