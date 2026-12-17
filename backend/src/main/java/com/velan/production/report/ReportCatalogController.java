package com.velan.production.report;

import com.velan.production.shared.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Reports Catalog", description = "Overview S5 reports catalog, preferences, and on-demand exports")
@RestController
@RequestMapping("/api/v1/reports/catalog")
public class ReportCatalogController {

    private final ReportCatalogService catalogService;
    private final ReportDeliveryService deliveryService;

    public ReportCatalogController(ReportCatalogService catalogService, ReportDeliveryService deliveryService) {
        this.catalogService = catalogService;
        this.deliveryService = deliveryService;
    }

    private static Set<String> permissionsOf(AuthenticatedUser user) {
        return user.roles() != null ? Set.copyOf(user.roles()) : Set.of();
    }

    private static boolean isAdmin(AuthenticatedUser user) {
        return user.roles() != null && user.roles().contains("ADMIN");
    }

    @Operation(summary = "List reports the current user may run")
    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public List<ReportCatalogService.ReportCatalogItem> listCatalog(@AuthenticationPrincipal AuthenticatedUser user) {
        return catalogService.listCatalogForUser(permissionsOf(user), isAdmin(user));
    }

    @Operation(summary = "List My Reports preferences for the current user")
    @GetMapping("/preferences")
    @PreAuthorize("isAuthenticated()")
    public List<ReportCatalogService.UserReportPreferenceItem> listPreferences(@AuthenticationPrincipal AuthenticatedUser user) {
        return catalogService.listPreferencesForUser(user.userId(), permissionsOf(user), isAdmin(user));
    }

    @Operation(summary = "Toggle a My Reports preference for the current user")
    @PutMapping("/preferences/{reportKey}")
    @PreAuthorize("isAuthenticated()")
    public ReportCatalogService.UserReportPreferenceItem savePreference(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable String reportKey,
            @RequestBody PreferenceToggleRequest body) {
        return catalogService.savePreference(user.userId(), reportKey, body.enabled(), permissionsOf(user), isAdmin(user));
    }

    @Operation(summary = "Export a catalog report as Excel")
    @GetMapping("/{reportKey}/export")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<byte[]> exportReport(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable String reportKey,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) String scNumber,
            @RequestParam(required = false) String poNumber,
            @RequestParam(required = false) String productId,
            @RequestParam(required = false) String operationId) throws IOException {
        catalogService.assertCanRun(reportKey, permissionsOf(user), isAdmin(user));
        List<List<String>> rows = catalogService.exportReportRows(reportKey, fromDate, toDate, scNumber, poNumber);
        byte[] bytes = ReportCatalogWorkbookBuilder.buildWorkbook(
                reportKey,
                ReportCatalogWorkbookBuilder.headersFor(reportKey),
                rows);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + reportKey.toLowerCase() + ".xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(bytes);
    }

    @Operation(summary = "Send enabled My Reports to the current user now (60s cooldown)")
    @PostMapping("/send-now")
    @PreAuthorize("isAuthenticated()")
    public ReportDeliveryService.DeliveryResult sendNow(@AuthenticationPrincipal AuthenticatedUser user) throws IOException {
        return deliveryService.sendUserReportsNow(user.userId(), permissionsOf(user), isAdmin(user));
    }

    @Operation(summary = "List report deliveries (own rows, or all rows for Admin)")
    @GetMapping("/deliveries")
    @PreAuthorize("isAuthenticated()")
    public List<ReportDeliveryService.DeliveryLogRow> listDeliveries(@AuthenticationPrincipal AuthenticatedUser user) {
        return deliveryService.listDeliveries(user.userId(), isAdmin(user));
    }

    public record PreferenceToggleRequest(boolean enabled) {}
}
