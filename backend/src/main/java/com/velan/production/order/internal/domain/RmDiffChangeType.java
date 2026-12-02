package com.velan.production.order.internal.domain;

/**
 * Type of difference detected between stored Production SC state and an incoming RM payload.
 */
public enum RmDiffChangeType {
    HEADER_REJECTED_IN_RM,
    ITEM_ADDED,
    ITEM_REMOVED,
    ITEM_QUANTITY_CHANGED,
    ITEM_RELINKED,
    ITEM_PRODUCT_SWAPPED,
    ITEM_SET_FLAG_CHANGED,
    ITEM_EXTENSION_CHANGED
}
