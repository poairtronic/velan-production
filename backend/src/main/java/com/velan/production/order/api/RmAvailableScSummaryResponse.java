package com.velan.production.order.api;

import java.time.Instant;

/**
 * Summary item for RM Size Cards available for on-demand import ({@code rm_sc_registry}
 * where {@code imported_sc_id IS NULL} and {@code rm_status NOT IN ('DRAFT', 'REJECTED')}).
 */
public record RmAvailableScSummaryResponse(
        String rmScId,
        String scNumber,
        String poNumber,
        String rmStatus,
        Long rmVersion,
        Instant rmUpdatedAt,
        Instant firstSeenAt,
        Instant lastSeenAt,
        boolean baseline,
        long openAttentionCount) {
}
