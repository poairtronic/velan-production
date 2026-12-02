package com.velan.production.integration.api.domain;

/**
 * Deletion tombstone type emitted by RM {@code GET /api/integration/sc}.
 */
public enum RmTombstoneType {
    SC_DELETED,
    ITEM_DELETED
}
