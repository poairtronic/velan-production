package com.velan.production.dashboard.api;

import com.velan.production.dashboard.DashboardFilter;
import com.velan.production.dashboard.DashboardResponse;
import com.velan.production.dashboard.DashboardScopeResolver;
import com.velan.production.dashboard.DashboardScopeResponse;
import com.velan.production.dashboard.ShopFloorDtos.ShopFloorResponse;
import com.velan.production.dashboard.ShopFloorService;
import com.velan.production.dashboard.domain.DashboardSection;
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

    public DashboardController(DashboardScopeResolver scopeResolver, ShopFloorService shopFloorService) {
        this.scopeResolver = scopeResolver;
        this.shopFloorService = shopFloorService;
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
}
