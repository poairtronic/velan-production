package com.velan.production.quality.api.domain;

/**
 * ECR delivery status persisted on {@code qc_exceptions.ecr_status} (V037).
 * Must match {@code chk_qc_exceptions_ecr_status} in V037.
 */
public enum EcrDeliveryStatus {
    PENDING,
    SENT,
    DEAD_LETTER,
    AMBIGUOUS_TIMEOUT,
    RESOLVED_MANUALLY
}
