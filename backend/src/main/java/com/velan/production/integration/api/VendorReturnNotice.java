package com.velan.production.integration.api;

import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.time.Instant;
import java.util.Objects;

/**
 * Vendor DC return status notice pulled from RM.
 * Production does not track vendor expected-return or actual-return dates.
 * DC items are matched by {@code productName} (part name), never by RM part number.
 * {@code status} is derived from {@code receivedQuantity} vs {@code dispatchedQuantity}.
 */
public record VendorReturnNotice(
        String rmDcId,
        String dcNumber,
        String rmScId,
        String sizeCardNo,
        String rmItemId,
        String productName,
        String vendorCode,
        String vendorName,
        String processName,
        String batchNumber,
        int dispatchedQuantity,
        int receivedQuantity,
        VendorDcStatus status,
        Instant rmCreatedAt) {

    public VendorReturnNotice {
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
        Objects.requireNonNull(status, "status must not be null");
        VendorDcStatus expectedStatus = deriveReturnStatus(dispatchedQuantity, receivedQuantity);
        if (status != expectedStatus) {
            throw new IllegalArgumentException(
                    "status must match derived return status (" + expectedStatus + ") for dispatched="
                            + dispatchedQuantity + ", received=" + receivedQuantity);
        }
    }

    public VendorReturnNotice(
            String rmDcId,
            String dcNumber,
            String sizeCardNo,
            String rmItemId,
            String productName,
            String vendorCode,
            String vendorName,
            String processName,
            String batchNumber,
            int dispatchedQuantity,
            int receivedQuantity,
            VendorDcStatus status) {
        this(rmDcId, dcNumber, null, sizeCardNo, rmItemId, productName, vendorCode, vendorName,
                processName, batchNumber, dispatchedQuantity, receivedQuantity, status, null);
    }

    public VendorReturnNotice(
            String dcNumber,
            String sizeCardNo,
            String productName,
            String vendorName,
            String processName,
            int dispatchedQuantity,
            int receivedQuantity,
            VendorDcStatus status) {
        this(null, dcNumber, null, sizeCardNo, null, productName, null, vendorName, processName, null,
                dispatchedQuantity, receivedQuantity, status, null);
    }

    public static VendorDcStatus deriveReturnStatus(int dispatchedQuantity, int receivedQuantity) {
        if (receivedQuantity <= 0) {
            return VendorDcStatus.NOT_RECEIVED;
        }
        if (receivedQuantity < dispatchedQuantity) {
            return VendorDcStatus.PARTIAL;
        }
        return VendorDcStatus.RECEIVED;
    }
}
