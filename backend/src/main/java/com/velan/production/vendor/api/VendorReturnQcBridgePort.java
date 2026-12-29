package com.velan.production.vendor.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface VendorReturnQcBridgePort {

    boolean isReturnQcEnabled();

    default boolean isV2Enabled() {
        return false;
    }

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

    default void recordV2BatchSubmissions(
            UUID vendorMarkId,
            UUID requestId,
            UUID scId,
            String qcMode,
            List<V2PieceVerdictSubmission> submissions,
            UUID actorId,
            Instant now) {
    }

    /**
     * Called after PM/Admin executes one of the 4 options on an Attention item.
     * For PRODUCTION-mode vendor QC failures awaiting a decision:
     * - CONTINUE (accept as is) -> sends PASS to RM immediately
     * - REJECT_AND_RESTART (reject and remake) -> sends CLOSE_NO_REWORK to RM immediately
     * - EXTRA_PROCESS / RETURN -> stores pm_disposition and waits until assignment
     */
    default void onPmDispositionExecuted(
            UUID pieceOperationId,
            UUID pieceId,
            String disposition,
            String reason,
            UUID actorId,
            Instant now) {
    }

    record V2PieceVerdictSubmission(
            UUID pieceOperationId,
            UUID pieceId,
            String verdict,
            String remark) {
    }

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
