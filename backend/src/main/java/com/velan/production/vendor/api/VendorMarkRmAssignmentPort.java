package com.velan.production.vendor.api;

import java.util.UUID;

public interface VendorMarkRmAssignmentPort {

    boolean isVendorRequestEnabled();

    UUID upsertRmVendor(String rmVendorId, String code, String name, boolean active);

    String getCurrentVerificationMode();

    void enqueueVendorDcRequest(
            UUID markId,
            UUID scId,
            String rmVendorId,
            String scNumber,
            String poNumber,
            String productName,
            String operationName,
            int quantity,
            String verificationMode,
            UUID requestId);

    /**
     * Checks if a piece has a pending PRODUCTION-mode vendor QC failure held after
     * PM chose EXTRA_PROCESS or RETURN (not yet sent to RM).
     */
    default java.util.Optional<PendingVendorReworkDecision> findPendingReworkDecisionForPiece(java.util.UUID pieceId) {
        return java.util.Optional.empty();
    }

    /**
     * Sends action=REWORK to RM when PM assigns a held failed piece to a vendor (no new vendor request).
     */
    default void sendVendorReworkDecision(
            java.util.List<PendingVendorReworkDecision> decisions,
            java.util.UUID assignedPieceOperationId,
            String rmVendorId,
            String rmVendorName,
            java.util.UUID actorId) {
    }

    /**
     * Sends action=CLOSE_NO_REWORK to RM when PM assigns a held failed piece in-house.
     */
    default void sendInHouseCloseNoRework(
            java.util.List<PendingVendorReworkDecision> decisions,
            java.util.UUID actorId) {
    }

    record PendingVendorReworkDecision(
            java.util.UUID verdictId,
            java.util.UUID pieceId,
            java.util.UUID pieceOperationId,
            java.util.UUID vendorMarkId,
            java.util.UUID requestId,
            java.util.UUID scId,
            String dcItemId,
            String pmDisposition,
            String remark) {
    }
}
