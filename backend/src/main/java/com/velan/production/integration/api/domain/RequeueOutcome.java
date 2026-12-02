package com.velan.production.integration.api.domain;

/**
 * Outcome of attempting to re-queue the latest stored RM Size Card inbox event to {@code PENDING}.
 */
public enum RequeueOutcome {
    REQUEUED,
    NOT_FOUND,
    ALREADY_PENDING,
    PAYLOAD_UNUSABLE
}
