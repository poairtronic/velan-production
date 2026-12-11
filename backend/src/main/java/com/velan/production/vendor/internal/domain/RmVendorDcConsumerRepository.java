package com.velan.production.vendor.internal.domain;

import com.velan.production.vendor.api.domain.RmDcAttentionCode;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ExistingTrackerState;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ResolutionContext;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Set-based persistence port for the Phase 35.4 RM {@code VENDOR_DC} consumer.
 */
public interface RmVendorDcConsumerRepository {

    record ExistingRmTrackerGroup(
            RmDcLineKey lineKey,
            List<UUID> trackerIds,
            String payloadHash,
            ExistingTrackerState aggregateState,
            boolean splitSet) {
    }

    record RmTrackerInsert(
            UUID id,
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            UUID vendorId,
            String dcNumber,
            int quantitySent,
            VendorDcStatus status,
            String rmDcId,
            String rmDcLineKey,
            int rmReceivedQty,
            VendorDcStatus rmReturnStatus,
            int rmDispatchedQty,
            String batchNo,
            String rmProcessName,
            Instant rmCreatedAt,
            String rmPayloadHash,
            Instant now) {
    }

    record RmTrackerRevisionUpdate(
            RmDcLineKey lineKey,
            boolean splitSet,
            int quantitySent,
            int rmReceivedQty,
            VendorDcStatus rmReturnStatus,
            int rmDispatchedQty,
            String batchNo,
            String rmProcessName,
            Instant rmCreatedAt,
            String rmPayloadHash,
            Instant now) {
    }

    record DcAttentionInsert(
            UUID id,
            RmDcAttentionCode reasonCode,
            String severity,
            String rmScId,
            UUID scId,
            String rmItemId,
            String scNumber,
            String detailJson,
            String fingerprint,
            Instant createdAt) {
    }

    record AttentionItemPayload(
            UUID id,
            String reasonCode,
            String status,
            String rmScId,
            String scNumber,
            String detailJson) {
    }

    record AutoCreatedVendor(UUID vendorId, String code, String name, boolean createdNow) {
    }

    ResolutionContext loadBatchResolutionContext(List<String> rmScIds, List<String> scNumbers);

    Map<RmDcLineKey, ExistingRmTrackerGroup> loadExistingRmTrackers(List<RmDcLineKey> lineKeys);

    AutoCreatedVendor getOrCreateVendor(String code, String name, Instant now);

    void insertRmTrackersBatch(List<RmTrackerInsert> inserts);

    void applyRevisionUpdatesBatch(List<RmTrackerRevisionUpdate> updates);

    void insertAttentionsBatch(List<DcAttentionInsert> inserts);

    int autoResolveOpenAttentionsByFingerprints(List<String> fingerprints, String resolutionNote, Instant resolvedAt);

    Optional<AttentionItemPayload> findAttentionById(UUID attentionId);

    void markAttentionResolved(UUID attentionId, UUID actorId, String resolutionNote, Instant resolvedAt);

    void markAttentionDismissed(UUID attentionId, UUID actorId, String note, Instant dismissedAt);
}
