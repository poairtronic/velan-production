package com.velan.production.vendor.api.domain;

/**
 * Attention reason codes raised by the Phase 35 RM {@code VENDOR_DC} consumer.
 * Mirrors the {@code RM_DC_*} constants in {@code RmAttentionReasonCode}.
 */
public enum RmDcAttentionCode {
    RM_DC_SC_UNKNOWN,
    RM_DC_SC_MATCH_NON_RM,
    RM_DC_SC_CANCELLED,
    RM_DC_PRODUCT_UNMATCHED,
    RM_DC_SET_SPLIT_REQUIRED,
    RM_DC_STEP_AMBIGUOUS,
    RM_DC_DUPLICATES_MANUAL,
    RM_DC_QTY_BELOW_TAGGED,
    RM_DC_RECEIVED_EXCEEDS_SENT,
    RM_DC_STATUS_REGRESSED,
    RM_DC_PRE_CUTOVER,
    RM_DC_DELETED
}
