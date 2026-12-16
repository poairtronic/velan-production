package com.velan.production.dashboard.api;

import com.velan.production.dashboard.AppDashboardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Dashboard - Application", description = "Overview S3 application dashboard endpoints")
@RestController
@RequestMapping("/api/v1/dashboard/app")
public class AppDashboardController {

    private final AppDashboardService appDashboardService;

    public AppDashboardController(AppDashboardService appDashboardService) {
        this.appDashboardService = appDashboardService;
    }

    @Operation(summary = "Get application dashboard summary")
    @GetMapping
    @PreAuthorize("@permissions.has('DASHBOARD_APP_VIEW')")
    public AppDashboardService.AppDashboardResponse getAppDashboard(
            @RequestParam(defaultValue = "false") boolean refresh) {
        return appDashboardService.getAppDashboard(refresh);
    }

    @Operation(summary = "Get paged active SC progress")
    @GetMapping("/sc-progress")
    @PreAuthorize("@permissions.has('DASHBOARD_APP_VIEW')")
    public AppDashboardService.PagedScProgressResponse getScProgress(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return appDashboardService.getScProgress(page, size);
    }

    @Operation(summary = "Drill down into a dashboard metric")
    @GetMapping("/drill/{metricKey}")
    @PreAuthorize("@permissions.has('DASHBOARD_APP_VIEW')")
    public AppDashboardService.PagedDrillResponse drill(
            @PathVariable String metricKey,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        return appDashboardService.drill(metricKey, page, size);
    }
}
