package com.velan.production.dashboard;

import com.velan.production.dashboard.QualityDashboardDtos.DecisionWaitingItem;
import com.velan.production.dashboard.QualityDashboardDtos.DispositionItem;
import com.velan.production.dashboard.QualityDashboardDtos.OutOfToleranceItem;
import java.util.List;

/**
 * Fixed-query-count repository for Phase 39.5 Quality Dashboard.
 */
public interface DashboardQualityRepository {

    List<OutOfToleranceItem> findOutOfToleranceItems(DashboardFilter filter, int limit, int offset);

    List<DecisionWaitingItem> findDecisionsWaiting(DashboardFilter filter, int limit, int offset);

    List<DispositionItem> findDispositions(DashboardFilter filter, List<String> dispositions, int limit, int offset);
}
