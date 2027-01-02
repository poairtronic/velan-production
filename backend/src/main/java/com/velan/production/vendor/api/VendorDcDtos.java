package com.velan.production.vendor.api;

import com.velan.production.vendor.api.domain.AttentionType;

import com.velan.production.vendor.api.domain.VendorDcSource;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class VendorDcDtos {

    private VendorDcDtos() {
    }

    public record CreateVendorDcRequest(
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            UUID vendorId,
            String dcNumber,
            Integer quantitySent
    ) {
    }

    public record ShortCloseVendorDcRequest(
            String reason
    ) {
    }

    public record InwardPieceOverrideRequest(
            UUID pieceId,
            String pieceCondition,
            String pieceRemarks
    ) {
    }

    public record InwardVendorDcRequest(
            List<UUID> pieceIds,
            String vendorChallanNumber,
            LocalDate receivedDate,
            String receiptCondition,
            String conditionRemarks,
            String carrierOrGateEntryRef,
            List<InwardPieceOverrideRequest> itemOverrides
    ) {
        public InwardVendorDcRequest(List<UUID> pieceIds) {
            this(pieceIds, null, null, null, null, null, null);
        }
    }

    public record InwardReceiptItemResponse(
            UUID pieceId,
            String serialNumber,
            String pieceCondition,
            String pieceRemarks
    ) {
    }

    public record InwardReceiptResponse(
            UUID id,
            UUID vendorDcTrackerId,
            String vendorChallanNumber,
            LocalDate receivedDate,
            String receiptCondition,
            String conditionRemarks,
            String carrierOrGateEntryRef,
            int pieceCount,
            UUID receivedBy,
            String receivedByName,
            Instant receivedAt,
            List<InwardReceiptItemResponse> items
    ) {
    }

    public record VendorDcResponse(
            UUID id,
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            UUID vendorId,
            String dcNumber,
            int quantitySent,
            int quantityReceived,
            VendorDcStatus status,
            VendorDcSource source,
            String rmDcId,
            String closedReason,
            UUID closedBy,
            Instant closedAt,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record VendorDcSummaryRow(
            UUID id,
            String dcNumber,
            UUID vendorId,
            String vendorName,
            UUID scId,
            String scNumber,
            UUID scProductId,
            String productName,
            UUID snapshotStepId,
            String stepName,
            int quantitySent,
            int quantityReceived,
            int outstanding,
            VendorDcStatus status,
            VendorDcSource source,
            VendorDcStatus rmStatus,
            int rmReceived,
            int awaitingTag,
            String batchNo,
            String closedReason,
            UUID closedBy,
            Instant closedAt,
            Instant createdAt,
            Instant updatedAt
    ) {
        public VendorDcSummaryRow(
                UUID id,
                String dcNumber,
                UUID vendorId,
                String vendorName,
                UUID scId,
                String scNumber,
                UUID scProductId,
                String productName,
                UUID snapshotStepId,
                String stepName,
                int quantitySent,
                int quantityReceived,
                int outstanding,
                VendorDcStatus status,
                VendorDcSource source,
                String closedReason,
                UUID closedBy,
                Instant closedAt,
                Instant createdAt,
                Instant updatedAt) {
            this(id, dcNumber, vendorId, vendorName, scId, scNumber, scProductId, productName,
                    snapshotStepId, stepName, quantitySent, quantityReceived, outstanding, status, source,
                    null, 0, 0, null, closedReason, closedBy, closedAt, createdAt, updatedAt);
        }
    }

    public record VendorDcPageResponse(
            List<VendorDcSummaryRow> items,
            int page,
            int size,
            long totalElements,
            int totalPages
    ) {
    }

    public record TaggedPieceItem(
            UUID pieceId,
            String serialNumber,
            String pieceStatus,
            UUID pieceOperationId,
            String operationStatus
    ) {
    }

    public record VendorDcDetailResponse(
            VendorDcSummaryRow dc,
            List<TaggedPieceItem> taggedPieces
    ) {
    }

    public record InwardCandidateItem(
            UUID pieceId,
            String serialNumber,
            String pieceStatus,
            UUID pieceOperationId
    ) {
    }

    public record InwardCandidatesResponse(
            UUID dcId,
            int remainingCapacity,
            List<InwardCandidateItem> candidates
    ) {
    }

    public record ProductVendorStepStatus(
            UUID snapshotStepId,
            int stepOrder,
            String operationCode,
            String operationName,
            int sent,
            int received,
            int outstanding,
            int eligible,
            boolean capacityConflict
    ) {
    }

    public record ProductVendorStatusResponse(
            UUID scProductId,
            List<ProductVendorStepStatus> steps
    ) {
    }

    public record VendorAttentionItem(
            AttentionType type,
            UUID scId,
            String scNumber,
            UUID scProductId,
            String productName,
            UUID snapshotStepId,
            String stepName,
            UUID dcId,
            String dcNumber,
            UUID vendorId,
            String vendorName,
            int count,
            String message
    ) {
    }

    public record VendorAttentionResponse(
            List<VendorAttentionItem> items
    ) {
    }

    public record PickStepRequest(UUID snapshotStepId) {
    }

    public record SplitSetRequest(int hmQty, int lmQty, UUID hmStepId, UUID lmStepId) {
    }

    public record LinkScRequest(UUID scId) {
    }

    public record DismissAttentionRequest(String note) {
    }

    public record ResolveAttentionResponse(UUID attentionId, boolean resolved, List<UUID> createdTrackerIds) {
    }
}
