package com.velan.production.integration.api;

/**
 * Read-only RM V1 delivery challan line item DTO from {@code GET /api/integration/dcs}.
 */
public record RmDcLineDto(
        String lineId,
        String dcItemId,
        String requestId,
        String scId,
        String scNumber,
        String productName,
        int qtySent,
        int qtyReceived,
        int actualReceivedQty,
        int qcPassedQty,
        int qcRejectedQty) {

    public RmDcLineDto(
            String lineId,
            String scId,
            String scNumber,
            String productName,
            int qtySent,
            int qtyReceived,
            int actualReceivedQty,
            int qcPassedQty,
            int qcRejectedQty) {
        this(lineId, lineId, null, scId, scNumber, productName, qtySent, qtyReceived, actualReceivedQty, qcPassedQty, qcRejectedQty);
    }
}
