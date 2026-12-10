package com.velan.production.quality.api;

import java.util.List;
import java.util.UUID;

/**
 * Request body for bulk releasing 1 to 150 replacement pieces.
 */
public record BulkReleaseReplacementsRequest(
        List<UUID> pieceIds,
        String note) {
}
