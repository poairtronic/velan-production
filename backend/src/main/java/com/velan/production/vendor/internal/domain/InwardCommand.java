package com.velan.production.vendor.internal.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record InwardCommand(
        UUID dcId,
        int quantityReceived,
        List<UUID> pieceIds,
        InwardReceiptMetadata receiptMetadata
) {
    public InwardCommand(UUID dcId, int quantityReceived, List<UUID> pieceIds) {
        this(dcId, quantityReceived, pieceIds, null);
    }

    public record InwardReceiptMetadata(
            String vendorChallanNumber,
            LocalDate receivedDate,
            InwardReceiptCondition receiptCondition,
            String conditionRemarks,
            String carrierOrGateEntryRef,
            List<InwardReceiptItemInput> itemOverrides
    ) {
    }

    public record InwardReceiptItemInput(
            UUID pieceId,
            InwardReceiptCondition pieceCondition,
            String pieceRemarks
    ) {
    }
}
