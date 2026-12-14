package com.velan.production.dashboard;

import com.velan.production.dashboard.ScProgressDashboardDtos.ProductProgressItem;
import com.velan.production.dashboard.ScProgressDashboardDtos.ReadinessMissingItem;
import com.velan.production.dashboard.ScProgressDashboardDtos.ScProgressItem;
import java.util.List;

/**
 * Fixed-query-count repository for Phase 39.6 SC Progress & Readiness Dashboard.
 */
public interface DashboardScProgressRepository {

    List<ScProgressItem> findScProgress(DashboardFilter filter, int limit, int offset);

    List<ProductProgressItem> findProductProgress(DashboardFilter filter, int limit, int offset);

    List<ReadinessMissingItem> findMissingTemplate(DashboardFilter filter, int limit, int offset);

    List<ReadinessMissingItem> findMissingDrawing(DashboardFilter filter, int limit, int offset);

    List<ReadinessMissingItem> findMissingTolerance(DashboardFilter filter, int limit, int offset);
}
