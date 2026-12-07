package com.velan.production.order.internal.domain;

/**
 * Material readiness status per {@code sc_products} line item (Phase 22).
 */
public enum MaterialStatus {
    NOT_ISSUED,
    PARTIALLY_ISSUED,
    ISSUED
}
