package com.velan.production.integration.api;

import java.util.List;
import java.util.Map;

/**
 * Response for {@code POST /api/v1/admin/integrations/rm/refresh}.
 */
public record RmRefreshResponse(
        String outcome,
        Map<String, String> entityStatuses,
        String message,
        List<RmScPollCompletedEvent.AutoImportFailure> autoImportFailures) {

    public RmRefreshResponse {
        autoImportFailures = autoImportFailures == null ? List.of() : List.copyOf(autoImportFailures);
    }

    public RmRefreshResponse(String outcome, Map<String, String> entityStatuses, String message) {
        this(outcome, entityStatuses, message, List.of());
    }
}
