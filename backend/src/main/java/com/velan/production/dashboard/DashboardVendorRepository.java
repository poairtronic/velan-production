package com.velan.production.dashboard;

import com.velan.production.dashboard.VendorDashboardDtos.AttentionItem;
import com.velan.production.dashboard.VendorDashboardDtos.ReturnAwaitingQcItem;
import com.velan.production.dashboard.VendorDashboardDtos.VendorDcItem;
import java.util.List;

/**
 * Fixed-query-count repository for Phase 39.4 Vendor Dashboard.
 */
public interface DashboardVendorRepository {

    List<VendorDcItem> findOpenDcItems(DashboardFilter filter, int limit, int offset);

    List<ReturnAwaitingQcItem> findReturnsAwaitingQc(DashboardFilter filter, int limit, int offset);

    List<AttentionItem> findOpenAttentionItems(DashboardFilter filter, int limit, int offset);
}
