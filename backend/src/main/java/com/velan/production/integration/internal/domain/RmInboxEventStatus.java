package com.velan.production.integration.internal.domain;

/**
 * Lifecycle state of an ingested RM inbox event.
 */
public enum RmInboxEventStatus {
    PENDING,
    CONSUMED,
    IGNORED,
    FAILED
}
