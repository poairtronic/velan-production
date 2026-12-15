package com.velan.production.dashboard;

import com.velan.production.dashboard.QualityDashboardDtos.QualityDashboardResponse;
import com.velan.production.dashboard.ScProgressDashboardDtos.ScProgressDashboardResponse;
import com.velan.production.dashboard.ShopFloorDtos.ShopFloorResponse;
import com.velan.production.dashboard.VendorDashboardDtos.VendorDashboardResponse;
import com.velan.production.dashboard.domain.DashboardSection;
import com.velan.production.order.api.PieceReadPort;
import com.velan.production.order.api.PieceSummaryResponse;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Service for Phase 39.7 Dashboard Summary, Drill-Down, and Caffeine Caching.
 */
@Service
public class DashboardSummaryService {

    private final DashboardScopeResolver scopeResolver;
    private final DashboardCacheService cacheService;
    private final ShopFloorService shopFloorService;
    private final VendorDashboardService vendorDashboardService;
    private final QualityDashboardService qualityDashboardService;
    private final ScProgressDashboardService scProgressDashboardService;
    private final PieceReadPort pieceReadPort;
    private final DashboardShopFloorRepository shopFloorRepository;

    public DashboardSummaryService(
            DashboardScopeResolver scopeResolver,
            DashboardCacheService cacheService,
            ShopFloorService shopFloorService,
            VendorDashboardService vendorDashboardService,
            QualityDashboardService qualityDashboardService,
            ScProgressDashboardService scProgressDashboardService,
            PieceReadPort pieceReadPort,
            DashboardShopFloorRepository shopFloorRepository) {
        this.scopeResolver = scopeResolver;
        this.cacheService = cacheService;
        this.shopFloorService = shopFloorService;
        this.vendorDashboardService = vendorDashboardService;
        this.qualityDashboardService = qualityDashboardService;
        this.scProgressDashboardService = scProgressDashboardService;
        this.pieceReadPort = pieceReadPort;
        this.shopFloorRepository = shopFloorRepository;
    }

    public DashboardSummaryResponse getSummary(
            AuthenticatedUser user, DashboardFilter filter, int limit, int offset, boolean refresh) {
        Set<DashboardSection> allowed = scopeResolver.resolveSections(user);
        String fk = filter + ":" + limit + ":" + offset;

        ShopFloorResponse shopFloor = (allowed.contains(DashboardSection.SHOP_FLOOR) || allowed.contains(DashboardSection.OPERATOR_WORK))
                ? cacheService.getOrCompute(user, "SHOP_FLOOR", fk, refresh, () -> shopFloorService.getShopFloorStatus(user, filter))
                : null;

        VendorDashboardResponse vendor = allowed.contains(DashboardSection.VENDOR)
                ? cacheService.getOrCompute(user, "VENDOR", fk, refresh, () -> vendorDashboardService.getVendorStatus(user, filter, limit, offset))
                : null;

        QualityDashboardResponse quality = allowed.contains(DashboardSection.QUALITY)
                ? cacheService.getOrCompute(user, "QUALITY", fk, refresh, () -> qualityDashboardService.getQualityStatus(user, filter, limit, offset))
                : null;

        ScProgressDashboardResponse scProgress = allowed.contains(DashboardSection.SC_PROGRESS)
                ? cacheService.getOrCompute(user, "SC_PROGRESS", fk, refresh, () -> scProgressDashboardService.getScProgress(user, filter, limit, offset))
                : null;

        return new DashboardSummaryResponse(shopFloor, vendor, quality, scProgress);
    }

    public PageQuery.PageResult<PieceSummaryResponse> drillDownPieces(
            AuthenticatedUser user, UUID scId, UUID scProductId, int page, int size) {
        Set<DashboardSection> allowed = scopeResolver.resolveSections(user);
        if (allowed.isEmpty()) {
            throw new org.springframework.security.access.AccessDeniedException("Caller has no dashboard access");
        }
        List<String> roles = user != null && user.roles() != null ? user.roles() : List.of();
        if (roles.contains("OPERATOR") && !roles.contains("ADMIN") && !roles.contains("PM") && !roles.contains("MANAGEMENT")) {
            UUID operatorUserId = user != null ? user.userId() : null;
            Set<UUID> ownPieceIds = shopFloorRepository
                    .findActivePiecesWithOperations(new DashboardFilter(null, null, scId, scProductId, null, null))
                    .stream()
                    .filter(r -> operatorUserId != null && operatorUserId.equals(r.scheduledOperatorId())
                            && ("PENDING".equals(r.opStatus()) || "OPENED".equals(r.opStatus())))
                    .map(r -> r.pieceId())
                    .collect(java.util.stream.Collectors.toSet());
            var all = pieceReadPort.listProductPieces(scId, scProductId, null, null, page, size);
            var filtered = all.items().stream().filter(p -> ownPieceIds.contains(p.pieceId())).toList();
            return new PageQuery.PageResult<>(filtered, filtered.size(), all.page(), all.size(), all.totalPages());
        }
        if (roles.contains("QC") && !roles.contains("ADMIN") && !roles.contains("PM") && !roles.contains("MANAGEMENT")) {
            return pieceReadPort.listProductPieces(scId, scProductId, "ON_HOLD_QC_FAILED", null, page, size);
        }
        return pieceReadPort.listProductPieces(scId, scProductId, null, null, page, size);
    }
}
