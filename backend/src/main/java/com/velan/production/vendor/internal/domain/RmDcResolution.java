package com.velan.production.vendor.internal.domain;

import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Pure resolution outcome for an {@link RmDcLine}: either a resolved Production target
 * or one or more {@link RmAttentionReasonCode}s (unresolved lines create no tracker row).
 */
public record RmDcResolution(
        boolean resolved,
        UUID scId,
        UUID scProductId,
        UUID snapshotStepId,
        UUID vendorId,
        boolean vendorAutoCreateNeeded,
        boolean capacityConflict,
        List<RmAttentionReasonCode> reasonCodes,
        String detail) {

    public RmDcResolution {
        reasonCodes = reasonCodes == null ? List.of() : List.copyOf(reasonCodes);
        if (resolved && (scId == null || scProductId == null || snapshotStepId == null)) {
            throw new IllegalArgumentException("Resolved outcome requires scId, scProductId, and snapshotStepId");
        }
        if (resolved && vendorId == null && !vendorAutoCreateNeeded) {
            throw new IllegalArgumentException("Resolved outcome requires vendorId or vendorAutoCreateNeeded");
        }
        if (!resolved && reasonCodes.isEmpty()) {
            throw new IllegalArgumentException("Unresolved outcome requires at least one reasonCode");
        }
    }

    public static RmDcResolution resolved(
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            UUID vendorId,
            boolean vendorAutoCreateNeeded,
            boolean capacityConflict) {
        return new RmDcResolution(
                true, scId, scProductId, snapshotStepId, vendorId, vendorAutoCreateNeeded,
                capacityConflict, List.of(), null);
    }

    public static RmDcResolution unresolved(List<RmAttentionReasonCode> reasonCodes, String detail) {
        Objects.requireNonNull(reasonCodes, "reasonCodes must not be null");
        return new RmDcResolution(false, null, null, null, null, false, false, reasonCodes, detail);
    }

    public static RmDcResolution unresolved(RmAttentionReasonCode reasonCode, String detail) {
        return unresolved(List.of(Objects.requireNonNull(reasonCode, "reasonCode must not be null")), detail);
    }
}
