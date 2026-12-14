package com.velan.production.dashboard;

import com.velan.production.dashboard.QualityDashboardDtos.QualityDashboardResponse;
import com.velan.production.dashboard.ScProgressDashboardDtos.ScProgressDashboardResponse;
import com.velan.production.dashboard.ShopFloorDtos.ShopFloorResponse;
import com.velan.production.dashboard.VendorDashboardDtos.VendorDashboardResponse;

/**
 * Role-scoped summary response containing only the caller's allowed sections.
 */
public record DashboardSummaryResponse(
        ShopFloorResponse shopFloor,
        VendorDashboardResponse vendor,
        QualityDashboardResponse quality,
        ScProgressDashboardResponse scProgress) {
}
