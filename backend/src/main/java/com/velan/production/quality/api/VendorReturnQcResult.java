package com.velan.production.quality.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record VendorReturnQcResult(
        int returnedCount,
        List<ReturnedVendorOperationItem> items) {

    public record ReturnedVendorOperationItem(
            UUID pieceOperationId,
            UUID pieceId,
            UUID scId,
            UUID vendorDcTrackerId,
            String serialNumber,
            String fromStatus,
            String toStatus,
            Instant submittedAt,
            long version) {
    }
}
