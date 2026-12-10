package com.velan.production.quality.api;

import java.util.List;

/**
 * Response body for bulk replacement piece release.
 */
public record BulkReleaseReplacementsResponse(
        int releasedCount,
        List<ReleaseReplacementResult> pieces) {
}
