package com.velan.production.integration.api;

import java.util.Map;

/**
 * Response for {@code POST /api/v1/admin/integrations/rm/refresh}.
 */
public record RmRefreshResponse(
        String outcome,
        Map<String, String> entityStatuses,
        String message) {
}
