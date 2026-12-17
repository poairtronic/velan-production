package com.velan.production.dashboard.api;

import com.velan.production.dashboard.PersonalDashboardService;
import com.velan.production.shared.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Set;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Dashboard - Personal", description = "Overview S4 personal dashboard endpoints")
@RestController
@RequestMapping("/api/v1/dashboard/personal")
public class PersonalDashboardController {

    private final PersonalDashboardService personalDashboardService;

    public PersonalDashboardController(PersonalDashboardService personalDashboardService) {
        this.personalDashboardService = personalDashboardService;
    }

    @Operation(summary = "Get personal dashboard for the authenticated user")
    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public PersonalDashboardService.PersonalDashboardResponse getPersonalDashboard(
            @AuthenticationPrincipal AuthenticatedUser user) {
        Set<String> roles = user.roles() != null ? Set.copyOf(user.roles()) : Set.of();
        return personalDashboardService.getPersonalDashboard(user.userId(), roles);
    }

    @Operation(summary = "Get QC-failed pieces drill-down for the authenticated operator")
    @GetMapping("/drill/qc-failed")
    @PreAuthorize("isAuthenticated()")
    public PersonalDashboardService.PagedQcFailedDrillResponse getQcFailedDrill(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        return personalDashboardService.getQcFailedDrill(user.userId(), page, size);
    }
}
