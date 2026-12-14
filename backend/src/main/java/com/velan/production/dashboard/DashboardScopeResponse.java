package com.velan.production.dashboard;

import com.velan.production.dashboard.domain.DashboardSection;
import java.util.List;
import java.util.Set;

/**
 * Caller's resolved dashboard scope.
 */
public record DashboardScopeResponse(
        List<String> roles,
        Set<DashboardSection> allowedSections) {
}
