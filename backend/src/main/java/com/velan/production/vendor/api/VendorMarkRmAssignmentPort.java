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
}
