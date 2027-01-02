package com.velan.production.vendor.internal.domain;

import com.velan.production.shared.error.ValidationException;
import com.velan.production.vendor.internal.domain.InwardCommand.InwardReceiptItemInput;
import com.velan.production.vendor.internal.domain.InwardCommand.InwardReceiptMetadata;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class VendorDcValidator {

    public static final int MIN_REASON_LENGTH_EXCLUSIVE = 10;
    public static final int MAX_BULK_PIECES = 150;
    public static final int MAX_DC_NUMBER_LENGTH = 64;

    private VendorDcValidator() {
    }

    public static String requireValidReason(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.length() <= MIN_REASON_LENGTH_EXCLUSIVE) {
            throw new ValidationException(
                    "Reason must be longer than " + MIN_REASON_LENGTH_EXCLUSIVE + " characters");
        }
        return trimmed;
    }

    public static void validateCreate(CreateDcCommand command) {
        if (command == null) {
            throw new ValidationException("CreateDcCommand must not be null");
        }
        if (command.scId() == null) {
            throw new ValidationException("scId is required");
        }
        if (command.scProductId() == null) {
            throw new ValidationException("scProductId is required");
        }
        if (command.snapshotStepId() == null) {
            throw new ValidationException("snapshotStepId is required");
        }
        if (command.vendorId() == null) {
            throw new ValidationException("vendorId is required");
        }
        String dcNum = command.dcNumber() == null ? "" : command.dcNumber().trim();
        if (dcNum.isEmpty() || dcNum.length() > MAX_DC_NUMBER_LENGTH) {
            throw new ValidationException("dcNumber must be 1.." + MAX_DC_NUMBER_LENGTH + " characters");
        }
        if (command.quantitySent() <= 0) {
            throw new ValidationException("quantitySent must be > 0");
        }
    }

    public static void validateInward(InwardCommand command) {
        if (command == null) {
            throw new ValidationException("InwardCommand must not be null");
        }
        if (command.dcId() == null) {
            throw new ValidationException("dcId is required");
        }
        List<UUID> pieceIds = command.pieceIds();
        if (pieceIds == null || pieceIds.isEmpty()) {
            throw new ValidationException("pieceIds must contain 1.." + MAX_BULK_PIECES + " items");
        }
        if (pieceIds.size() > MAX_BULK_PIECES) {
            throw new ValidationException("pieceIds must contain at most " + MAX_BULK_PIECES + " items");
        }
        if (command.quantityReceived() != pieceIds.size()) {
            throw new ValidationException("quantityReceived must equal pieceIds.size() (Q34-14)");
        }
        Set<UUID> seen = new HashSet<>(pieceIds.size());
        for (UUID id : pieceIds) {
            if (id == null) {
                throw new ValidationException("pieceIds must not contain null entries");
            }
            if (!seen.add(id)) {
                throw new ValidationException("Duplicate pieceId: " + id);
            }
        }
        if (command.receiptMetadata() != null) {
            validateReceiptMetadata(command.receiptMetadata());
        }
    }

    private static void validateReceiptMetadata(InwardReceiptMetadata metadata) {
        String challan = metadata.vendorChallanNumber() == null ? "" : metadata.vendorChallanNumber().trim();
        if (challan.isEmpty() || challan.length() > MAX_DC_NUMBER_LENGTH) {
            throw new ValidationException("Vendor challan number must be 1.." + MAX_DC_NUMBER_LENGTH + " characters");
        }
        if (metadata.receivedDate() == null) {
            throw new ValidationException("Received date is required");
        }
        if (metadata.receivedDate().isAfter(LocalDate.now())) {
            throw new ValidationException("Received date cannot be in the future");
        }
        if (metadata.receiptCondition() == null) {
            throw new ValidationException("Receipt condition is required");
        }
        String remarks = metadata.conditionRemarks() == null ? "" : metadata.conditionRemarks().trim();
        if (metadata.receiptCondition() != InwardReceiptCondition.GOOD && remarks.length() < 10) {
            throw new ValidationException("Condition remarks must be at least 10 characters when condition is not GOOD");
        }
        String gateRef = metadata.carrierOrGateEntryRef() == null ? "" : metadata.carrierOrGateEntryRef().trim();
        if (gateRef.length() > 100) {
            throw new ValidationException("Carrier / gate entry reference must be at most 100 characters");
        }
        if (metadata.itemOverrides() != null) {
            for (InwardReceiptItemInput ov : metadata.itemOverrides()) {
                if (ov == null || ov.pieceCondition() == null) {
                    continue;
                }
                String ovRemarks = ov.pieceRemarks() == null ? "" : ov.pieceRemarks().trim();
                if (ov.pieceCondition() != InwardReceiptCondition.GOOD
                        && ovRemarks.length() < 10
                        && remarks.length() < 10) {
                    throw new ValidationException(
                            "Remarks (>= 10 chars) are required for piece " + ov.pieceId() + " marked " + ov.pieceCondition());
                }
            }
        }
    }

    public static void validateShortClose(ShortCloseCommand command) {
        if (command == null) {
            throw new ValidationException("ShortCloseCommand must not be null");
        }
        if (command.dcId() == null) {
            throw new ValidationException("dcId is required");
        }
        requireValidReason(command.reason());
    }
}
