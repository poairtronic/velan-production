package com.velan.production.integration.api;

/**
 * Request body for {@code POST /api/v1/admin/integrations/ecr/outbox/{id}/resolve}.
 */
public record EcrResolveRequest(
        String reportNumber,
        String reportId,
        String reason) {
}
