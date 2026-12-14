package com.velan.production.dashboard;

import com.velan.production.dashboard.ShopFloorAggregator.ActivePieceOpRow;
import com.velan.production.dashboard.ShopFloorAggregator.VendorStepKey;
import com.velan.production.dashboard.ShopFloorDtos.MachineLoadRow;
import com.velan.production.dashboard.ShopFloorDtos.OperatorLoadRow;
import com.velan.production.dashboard.ShopFloorDtos.TurnaroundSummary;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Fixed-query-count repository for Phase 39.3 Shop Floor Status.
 */
public interface DashboardShopFloorRepository {

    List<ActivePieceOpRow> findActivePiecesWithOperations(DashboardFilter filter);

    Map<VendorStepKey, Long> findUntaggedOpenDcQuantities(DashboardFilter filter);

    List<MachineLoadRow> findMachineLoads(DashboardFilter filter);

    List<OperatorLoadRow> findOperatorLoads(DashboardFilter filter, UUID operatorOnlyUserId);

    TurnaroundSummary findTurnaroundSummary(DashboardFilter filter, UUID operatorOnlyUserId);
}
