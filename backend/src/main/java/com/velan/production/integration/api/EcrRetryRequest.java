package com.velan.production.integration.api;

/**
 * Request body for {@code POST /api/v1/admin/integrations/ecr/outbox/{id}/retry}.
 */
public record EcrRetryRequest(
        boolean ambiguousConfirmed,
        String reason) {
}
