package com.velan.production.integration.internal.domain;

/**
 * Known event types written to outbox_events.
 */
public enum OutboxEventType {
    ECR_EXCEPTION_RAISED,
    STORAGE_DELETE,
    RM_VENDOR_DC_REQUEST_CREATE,
    RM_VENDOR_QC_VERDICT
}
