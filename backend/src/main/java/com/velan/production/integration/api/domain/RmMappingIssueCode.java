package com.velan.production.integration.api.domain;

/**
 * Structured reason codes emitted when an RM SC payload or item cannot be mapped cleanly (never silently dropped).
 */
public enum RmMappingIssueCode {
    MISSING_RM_SC_ID,
    BLANK_SC_NUMBER,
    BLANK_PO_NUMBER,
    UNKNOWN_STATUS,
    EMPTY_ITEMS,
    MISSING_RM_ITEM_ID,
    BLANK_PART_NAME,
    INVALID_QUANTITY_FORMAT,
    FRACTIONAL_QUANTITY,
    NON_POSITIVE_QUANTITY,
    DUPLICATE_PART_NAME_IN_SC,
    INVALID_CONTRACT_PAYLOAD,
    INVALID_TOMBSTONE
}
