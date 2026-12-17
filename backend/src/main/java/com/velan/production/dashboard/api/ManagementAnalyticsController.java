package com.velan.production.dashboard.api;

import com.velan.production.dashboard.ManagementAnalyticsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Dashboard - Management Analytics", description = "Overview S7 management analytics endpoints")
@RestController
@RequestMapping("/api/v1/analytics")
public class ManagementAnalyticsController {

    private final ManagementAnalyticsService analyticsService;

    public ManagementAnalyticsController(ManagementAnalyticsService analyticsService) {
        this.analyticsService = analyticsService;
    }

    @Operation(summary = "Get lookup options for analytics dropdown filters")
    @GetMapping("/lookups")
    @PreAuthorize("@permissions.has('ANALYTICS_VIEW')")
    public ManagementAnalyticsService.LookupsResponse getLookups() {
        return analyticsService.getLookups();
    }

    @Operation(summary = "Get management analytics summary")
    @GetMapping("/summary")
    @PreAuthorize("@permissions.has('ANALYTICS_VIEW')")
    public ManagementAnalyticsService.AnalyticsSummaryResponse getSummary(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) String scId) {
        return analyticsService.getSummary(fromDate, toDate, scId);
    }

    @Operation(summary = "Drill down into an analytics metric")
    @GetMapping("/drill/{target}")
    @PreAuthorize("@permissions.has('ANALYTICS_VIEW')")
    public List<ManagementAnalyticsService.DrillRow> drill(
            @PathVariable String target,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        return analyticsService.getDrill(target, page, size);
    }

    @Operation(summary = "Export analytics drill-down to Excel")
    @GetMapping("/drill/{target}/export")
    @PreAuthorize("@permissions.has('ANALYTICS_VIEW')")
    public ResponseEntity<byte[]> exportDrill(@PathVariable String target) throws IOException {
        byte[] bytes = analyticsService.exportDrill(target);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"analytics-" + target + ".xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(bytes);
    }
}
