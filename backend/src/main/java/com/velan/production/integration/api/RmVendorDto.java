package com.velan.production.integration.api;

/**
 * Read-only RM V1 vendor DTO from {@code GET /api/integration/vendors}.
 */
public record RmVendorDto(
        String id,
        String code,
        String name,
        boolean active) {
}
