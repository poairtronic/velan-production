package com.velan.production.vendor.api;

import java.util.UUID;

/**
 * Raised at SC / vendor-DC level when RM vendor DC attention items are recorded.
 * Intentionally carries no {@code sectionId} because attention reasons include unmatched/unknown
 * SC/product lines and global reconciliation runs that do not map to a single section.
 */
public record VendorDcAttentionRaisedEvent(
        UUID scId,
        UUID runId,
        int attentionCount
) {
}
