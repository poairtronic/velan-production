package com.velan.production.dashboard;

import com.velan.production.shared.security.AuthenticatedUser;
import java.util.List;
import java.util.Set;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Dashboard foundation endpoints.
 */
@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardController {

    private final DashboardScopeResolver scopeResolver;

    public DashboardController(DashboardScopeResolver scopeResolver) {
        this.scopeResolver = scopeResolver;
    }

    @GetMapping("/scope")
    @PreAuthorize("@permissions.has('DASHBOARD_VIEW')")
    public DashboardResponse<DashboardScopeResponse> getScope(@AuthenticationPrincipal AuthenticatedUser user) {
        Set<DashboardSection> sections = scopeResolver.resolveSections(user);
        List<String> roles = user != null && user.roles() != null ? user.roles() : List.of();
        return DashboardResponse.live(new DashboardScopeResponse(roles, sections));
    }
}
