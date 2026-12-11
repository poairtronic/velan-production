package com.velan.production.vendor.internal.domain;

import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Normalized RM {@code VENDOR_DC} line ready for pure resolution against Production state.
 */
public record RmDcLine(
        RmDcLineKey key,
        String dcNumber,
        String rmScId,
        String sizeCardNo,
        String productName,
        String normalizedProductName,
        String vendorCode,
        String vendorName,
        String processName,
        String normalizedProcessName,
        String batchNo,
        int dispatchedQuantity,
        int receivedQuantity,
        VendorDcStatus returnStatus,
        Instant rmCreatedAt,
        String payloadHash) {

    public RmDcLine {
        Objects.requireNonNull(key, "key must not be null");
        if (dcNumber == null || dcNumber.isBlank()) {
            throw new IllegalArgumentException("dcNumber must not be blank");
        }
        if (sizeCardNo == null || sizeCardNo.isBlank()) {
            throw new IllegalArgumentException("sizeCardNo must not be blank");
        }
        if (productName == null || productName.isBlank()) {
            throw new IllegalArgumentException("productName must not be blank");
        }
        if (vendorName == null || vendorName.isBlank()) {
            throw new IllegalArgumentException("vendorName must not be blank");
        }
        if (processName == null || processName.isBlank()) {
            throw new IllegalArgumentException("processName must not be blank");
        }
        if (dispatchedQuantity <= 0) {
            throw new IllegalArgumentException("dispatchedQuantity must be positive");
        }
        if (receivedQuantity < 0) {
            throw new IllegalArgumentException("receivedQuantity must not be negative");
        }
        Objects.requireNonNull(returnStatus, "returnStatus must not be null");
    }

    public static RmDcLine from(VendorReturnNotice notice, String payloadHash) {
        Objects.requireNonNull(notice, "notice must not be null");
        return new RmDcLine(
                RmDcLineKey.from(notice),
                notice.dcNumber().trim(),
                trimOrNull(notice.rmScId()),
                notice.sizeCardNo().trim(),
                notice.productName().trim(),
                normalizeName(notice.productName()),
                trimOrNull(notice.vendorCode()),
                notice.vendorName().trim(),
                notice.processName().trim(),
                normalizeName(notice.processName()),
                trimOrNull(notice.batchNumber()),
                notice.dispatchedQuantity(),
                notice.receivedQuantity(),
                notice.status(),
                notice.rmCreatedAt(),
                trimOrNull(payloadHash));
    }

    private static final Pattern ALL_WHITESPACE = Pattern.compile("\\s+");

    public static String normalizeName(String name) {
        if (name == null) {
            return "";
        }
        return ALL_WHITESPACE.matcher(name).replaceAll("").toLowerCase(Locale.ROOT);
    }

    private static String trimOrNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
