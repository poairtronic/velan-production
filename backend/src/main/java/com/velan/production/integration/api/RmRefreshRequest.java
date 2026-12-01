package com.velan.production.integration.api;

import java.util.List;

/**
 * Optional request body for {@code POST /api/v1/admin/integrations/rm/refresh}.
 */
public record RmRefreshRequest(List<String> entityTypes) {
}
