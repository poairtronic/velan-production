package com.velan.production.integration.api.domain;

/**
 * External RM {@code sales_order_components.status} vocabulary (including legacy {@code ACTIVE}).
 */
public enum RmScStatus {
    DRAFT,
    SUBMITTED,
    STORES_PENDING,
    PARTIALLY_ISSUED,
    ISSUED,
    IN_PRODUCTION,
    ADDITIONAL_REQUEST,
    COMPLETED,
    CLOSED,
    REJECTED,
    ACTIVE;

    public static RmScStatus parseOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return RmScStatus.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
