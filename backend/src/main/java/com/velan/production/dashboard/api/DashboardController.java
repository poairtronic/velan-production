package com.velan.production.dashboard.api;

import com.velan.production.dashboard.DashboardFilter;
import com.velan.production.dashboard.DashboardResponse;
import com.velan.production.dashboard.DashboardScopeResolver;
import com.velan.production.dashboard.DashboardScopeResponse;
import com.velan.production.dashboard.DashboardSummaryResponse;
import com.velan.production.dashboard.DashboardSummaryService;
import com.velan.production.dashboard.QualityDashboardDtos.QualityDashboardResponse;
import com.velan.production.dashboard.QualityDashboardService;
import com.velan.production.dashboard.ScProgressDashboardDtos.ScProgressDashboardResponse;
import com.velan.production.dashboard.ScProgressDashboardService;
import com.velan.production.dashboard.ShopFloorDtos.ShopFloorResponse;
import com.velan.production.dashboard.ShopFloorService;
import com.velan.production.dashboard.VendorDashboardDtos.VendorDashboardResponse;
import com.velan.production.dashboard.VendorDashboardService;
import com.velan.production.dashboard.domain.DashboardSection;
import com.velan.production.order.api.PieceSummaryResponse;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Dashboard foundation and section endpoints.
 */
@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardController {

    private final DashboardScopeResolver scopeResolver;
    private final ShopFloorService shopFloorService;
    private final VendorDashboardService vendorDashboardService;
    private final QualityDashboardService qualityDashboardService;
    private final ScProgressDashboardService scProgressDashboardService;
    private final DashboardSummaryService summaryService;

    public DashboardController(
            DashboardScopeResolver scopeResolver,
            ShopFloorService shopFloorService,
            VendorDashboardService vendorDashboardService,
            QualityDashboardService qualityDashboardService,
            ScProgressDashboardService scProgressDashboardService,
            DashboardSummaryService summaryService) {
        this.scopeResolver = scopeResolver;
        this.shopFloorService = shopFloorService;
        this.vendorDashboardService = vendorDashboardService;
        this.qualityDashboardService = qualityDashboardService;
        this.scProgressDashboardService = scProgressDashboardService;
        this.summaryService = summaryService;
    }

    @GetMapping("/scope")
    @PreAuthorize("@permissions.has('DASHBOARD_VIEW')")
    public DashboardResponse<DashboardScopeResponse> getScope(@AuthenticationPrincipal AuthenticatedUser user) {
        Set<DashboardSection> sections = scopeResolver.resolveSections(user);
        List<String> roles = user != null && user.roles() != null ? user.roles() : List.of();
        return DashboardResponse.live(new DashboardScopeResponse(roles, sections));
    }

    @GetMapping("/shop-floor")
    @PreAuthorize("@permissions.has('DASHBOARD_VIEW')")
    public DashboardResponse<ShopFloorResponse> getShopFloor(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) UUID poId,
            @RequestParam(required = false) UUID sectionId) {
        DashboardFilter filter = new DashboardFilter(fromDate, toDate, scId, productId, poId, sectionId);
        return DashboardResponse.live(shopFloorService.getShopFloorStatus(user, filter));
    }

    @GetMapping("/vendor")
    @PreAuthorize("@permissions.has('DASHBOARD_VIEW')")
    public DashboardResponse<VendorDashboardResponse> getVendor(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) UUID poId,
            @RequestParam(required = false) UUID sectionId,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        int clampedLimit = Math.min(Math.max(limit, 1), 200);
        int clampedOffset = Math.max(offset, 0);
        DashboardFilter filter = new DashboardFilter(fromDate, toDate, scId, productId, poId, sectionId);
        return DashboardResponse.live(vendorDashboardService.getVendorStatus(user, filter, clampedLimit, clampedOffset));
    }

    @GetMapping("/quality")
    @PreAuthorize("@permissions.has('DASHBOARD_VIEW')")
    public DashboardResponse<QualityDashboardResponse> getQuality(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) UUID poId,
            @RequestParam(required = false) UUID sectionId,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        int clampedLimit = Math.min(Math.max(limit, 1), 200);
        int clampedOffset = Math.max(offset, 0);
        DashboardFilter filter = new DashboardFilter(fromDate, toDate, scId, productId, poId, sectionId);
        return DashboardResponse.live(qualityDashboardService.getQualityStatus(user, filter, clampedLimit, clampedOffset));
    }

    @GetMapping("/sc-progress")
    @PreAuthorize("@permissions.has('DASHBOARD_VIEW')")
    public DashboardResponse<ScProgressDashboardResponse> getScProgress(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) UUID poId,
            @RequestParam(required = false) UUID sectionId,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        int clampedLimit = Math.min(Math.max(limit, 1), 200);
        int clampedOffset = Math.max(offset, 0);
        DashboardFilter filter = new DashboardFilter(fromDate, toDate, scId, productId, poId, sectionId);
        return DashboardResponse.live(scProgressDashboardService.getScProgress(user, filter, clampedLimit, clampedOffset));
    }

    @GetMapping("/summary")
    @PreAuthorize("@permissions.has('DASHBOARD_VIEW')")
    public DashboardResponse<DashboardSummaryResponse> getSummary(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) UUID poId,
            @RequestParam(required = false) UUID sectionId,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "false") boolean refresh) {
        int clampedLimit = Math.min(Math.max(limit, 1), 200);
        int clampedOffset = Math.max(offset, 0);
        DashboardFilter filter = new DashboardFilter(fromDate, toDate, scId, productId, poId, sectionId);
        return DashboardResponse.live(summaryService.getSummary(user, filter, clampedLimit, clampedOffset, refresh));
    }

    @GetMapping("/drilldown/pieces")
    @PreAuthorize("@permissions.has('DASHBOARD_VIEW')")
    public DashboardResponse<PageQuery.PageResult<PieceSummaryResponse>> drillDownPieces(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam UUID scId,
            @RequestParam(required = false) UUID productId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        int clampedSize = Math.min(Math.max(size, 1), 200);
        return DashboardResponse.live(summaryService.drillDownPieces(user, scId, productId, Math.max(page, 0), clampedSize));
    }
}
