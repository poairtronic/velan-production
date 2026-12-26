package com.velan.production.vendor.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface VendorReturnQcBridgePort {

    boolean isReturnQcEnabled();

    Map<UUID, VendorOpInfo> lookupVendorOpInfo(List<UUID> pieceOperationIds);

    Map<UUID, VendorOpInfo> lookupVendorOpInfoForStep(UUID scProductId, UUID snapshotStepId);

    void recordSingleSubmission(
            UUID vendorMarkId,
            UUID requestId,
            UUID scId,
            UUID pieceOperationId,
            UUID pieceId,
            String verdict,
            String remark,
            UUID actorId,
            Instant now);

    void recordDualSubmission(
            UUID vendorMarkId,
            UUID requestId,
            UUID scId,
            UUID pieceOperationId,
            UUID pieceId,
            String verdict,
            String remark,
            UUID actorId,
            Instant now);

    record VendorOpInfo(
            UUID pieceOperationId,
            UUID vendorMarkId,
            UUID requestId,
            String verificationMode,
            String dcNumber,
            String vendorName,
            String activeVerdictStatus,
            String activeVerdict,
            String activeRemark,
            boolean differsFromRm) {
    }
}
