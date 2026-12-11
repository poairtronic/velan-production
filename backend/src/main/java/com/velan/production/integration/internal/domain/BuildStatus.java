package com.velan.production.integration.internal.domain;

public enum BuildStatus {
    BUILT,
    SKIPPED_MISSING_PO,
    SKIPPED_NOT_EXECUTED,
    SKIPPED_SC_CANCELLED,
    SKIPPED_NOT_ECR_TYPE
}
