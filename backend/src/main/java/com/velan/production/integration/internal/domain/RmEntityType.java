package com.velan.production.integration.internal.domain;

/**
 * RM entity categories ingested into the integration inbox and tracked by sync cursors.
 */
public enum RmEntityType {
    SC,
    MATERIAL_ISSUE,
    VENDOR_DC,
    ECR_ISSUE
}
