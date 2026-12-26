package com.velan.production.integration.api;

import java.time.Instant;
import java.util.List;

/**
 * Read-only RM V1 Type 1 delivery challan DTO from {@code GET /api/integration/dcs}.
 */
public record RmDcDto(
        String id,
        String dcNumber,
        String type,
        Instant date,
        String status,
        String vendorId,
        String vendorName,
        String processName,
        List<RmDcLineDto> items) {

    public RmDcDto {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
