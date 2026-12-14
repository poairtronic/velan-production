package com.velan.production.dashboard;

import com.velan.production.dashboard.ShopFloorDtos.ShopFloorResponse;
import com.velan.production.dashboard.domain.DashboardSection;
import com.velan.production.shared.security.AuthenticatedUser;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

/**
 * Service for Phase 39.3 Shop Floor Status.
 */
@Service
public class ShopFloorService {

    private final DashboardScopeResolver scopeResolver;
    private final DashboardShopFloorRepository repository;
    private final ShopFloorAggregator aggregator;

    public ShopFloorService(
            DashboardScopeResolver scopeResolver,
            DashboardShopFloorRepository repository,
            ShopFloorAggregator aggregator) {
        this.scopeResolver = scopeResolver;
        this.repository = repository;
        this.aggregator = aggregator;
    }

    public ShopFloorResponse getShopFloorStatus(AuthenticatedUser user, DashboardFilter filter) {
        Set<DashboardSection> allowed = scopeResolver.resolveSections(user);
        boolean hasFullShopFloor = allowed.contains(DashboardSection.SHOP_FLOOR);
        boolean hasOperatorWork = allowed.contains(DashboardSection.OPERATOR_WORK);

        if (!hasFullShopFloor && !hasOperatorWork) {
            throw new AccessDeniedException("Caller does not have access to shop-floor dashboard");
        }

        boolean qcOnly = hasFullShopFloor && user.roles().contains("QC")
                && !user.roles().contains("ADMIN")
                && !user.roles().contains("PM")
                && !user.roles().contains("MANAGEMENT");

        UUID operatorOnlyUserId = (!hasFullShopFloor && hasOperatorWork) ? user.userId() : null;

        var rows = repository.findActivePiecesWithOperations(filter);
        var untaggedDc = qcOnly || operatorOnlyUserId != null
                ? java.util.Map.<ShopFloorAggregator.VendorStepKey, Long>of()
                : repository.findUntaggedOpenDcQuantities(filter);
        var machineLoads = qcOnly || operatorOnlyUserId != null
                ? java.util.List.<ShopFloorDtos.MachineLoadRow>of()
                : repository.findMachineLoads(filter);
        var operatorLoads = qcOnly
                ? java.util.List.<ShopFloorDtos.OperatorLoadRow>of()
                : repository.findOperatorLoads(filter, operatorOnlyUserId);
        var turnaround = qcOnly
                ? new ShopFloorDtos.TurnaroundSummary(0, null)
                : repository.findTurnaroundSummary(filter, operatorOnlyUserId);

        return aggregator.aggregate(rows, untaggedDc, machineLoads, operatorLoads, turnaround, qcOnly, operatorOnlyUserId);
    }
}
