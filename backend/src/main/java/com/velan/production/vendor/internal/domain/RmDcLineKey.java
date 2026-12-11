package com.velan.production.vendor.internal.domain;

import com.velan.production.integration.api.VendorReturnNotice;
import java.util.Objects;

/**
 * Canonical RM DC line identity: {@code (rm_dc_id, rm_dc_line_key)}.
 * {@code itemNode.id} ({@code rmItemId}) is used strictly as a line key, never for product matching.
 */
public record RmDcLineKey(String rmDcId, String rmDcLineKey) {

    public RmDcLineKey {
        if (rmDcId == null || rmDcId.isBlank()) {
            throw new IllegalArgumentException("rmDcId must not be blank");
        }
        if (rmDcLineKey == null || rmDcLineKey.isBlank()) {
            throw new IllegalArgumentException("rmDcLineKey must not be blank");
        }
        rmDcId = rmDcId.trim();
        rmDcLineKey = rmDcLineKey.trim();
    }

    public static RmDcLineKey from(VendorReturnNotice notice) {
        Objects.requireNonNull(notice, "notice must not be null");
        String dcKey = firstNonBlank(notice.rmDcId(), notice.dcNumber());
        String lineKey = firstNonBlank(notice.rmItemId(), notice.productName());
        return new RmDcLineKey(dcKey, lineKey);
    }

    private static String firstNonBlank(String primary, String fallback) {
        if (primary != null && !primary.isBlank()) {
            return primary.trim();
        }
        return fallback == null ? null : fallback.trim();
    }
}
