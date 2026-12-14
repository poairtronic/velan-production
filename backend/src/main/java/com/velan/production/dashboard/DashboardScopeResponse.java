package com.velan.production.dashboard;

import java.util.List;
import java.util.Set;

/**
 * Caller's resolved dashboard scope.
 */
public record DashboardScopeResponse(
        List<String> roles,
        Set<DashboardSection> allowedSections) {
}
