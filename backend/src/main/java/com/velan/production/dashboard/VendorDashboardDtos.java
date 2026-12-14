package com.velan.production.dashboard;

import java.util.List;
import java.util.UUID;

/**
 * DTOs for Phase 39.4 Vendor Status Dashboard (Q39-16, Q39-20).
 */
public final class VendorDashboardDtos {

    private VendorDashboardDtos() {
    }

    public record VendorDashboardResponse(
            long totalAtVendor,
            long totalPartialReturns,
            long totalReturnsAwaitingQc,
            long totalAttentionItems,
            List<VendorDcItem> atVendorItems,
            List<VendorDcItem> partialReturnItems,
            List<ReturnAwaitingQcItem> returnsAwaitingQc,
            List<AttentionItem> attentionItems) {
    }

    public record VendorDcItem(
            UUID dcId,
            String dcNumber,
            String dcStatus,
            UUID vendorId,
            String vendorCode,
            String vendorName,
            UUID scId,
            String scNumber,
            UUID productId,
            String productName,
            UUID operationId,
            String operationCode,
            int quantitySent,
            long taggedCount,
            long untaggedAtVendor,
            boolean capacityConflict) {
    }

    public record ReturnAwaitingQcItem(
            UUID pieceOperationId,
            UUID pieceId,
            String serialNumber,
            UUID scId,
            String scNumber,
            UUID productId,
            String productName,
            UUID operationId,
            String operationCode,
            UUID dcId,
            String dcNumber,
            String opStatus) {
    }

    public record AttentionItem(
            UUID id,
            UUID scId,
            String dcNumber,
            String reasonCode,
            String status) {
    }
}
