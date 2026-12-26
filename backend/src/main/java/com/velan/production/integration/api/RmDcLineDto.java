package com.velan.production.integration.api;

/**
 * Read-only RM V1 delivery challan line item DTO from {@code GET /api/integration/dcs}.
 */
public record RmDcLineDto(
        String lineId,
        String scId,
        String scNumber,
        String productName,
        int qtySent,
        int qtyReceived,
        int actualReceivedQty,
        int qcPassedQty,
        int qcRejectedQty) {
}
