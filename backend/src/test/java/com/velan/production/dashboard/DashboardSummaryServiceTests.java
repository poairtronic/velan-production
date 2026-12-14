package com.velan.production.dashboard;

import com.velan.production.dashboard.QualityDashboardDtos.QualityDashboardResponse;
import com.velan.production.dashboard.ScProgressDashboardDtos.ReadinessSummary;
import com.velan.production.dashboard.ScProgressDashboardDtos.ScProgressDashboardResponse;
import com.velan.production.dashboard.ShopFloorDtos.ShopFloorResponse;
import com.velan.production.dashboard.ShopFloorDtos.TurnaroundSummary;
import com.velan.production.dashboard.VendorDashboardDtos.VendorDashboardResponse;
import com.velan.production.order.api.PieceReadPort;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.PermissionService;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DashboardSummaryServiceTests {

    @Test
    void summaryTotalsEqualSectionTotalsAndNoCrossUserCacheHits() {
        UUID pm1 = UUID.randomUUID();
        UUID pm2 = UUID.randomUUID();
        PermissionRepository permRepo = mock(PermissionRepository.class);
        when(permRepo.findUserOverrides(pm1)).thenReturn(Map.of());
        when(permRepo.findRolePermissions(pm1)).thenReturn(Set.of("DASHBOARD_VIEW"));
        when(permRepo.findUserOverrides(pm2)).thenReturn(Map.of());
        when(permRepo.findRolePermissions(pm2)).thenReturn(Set.of("DASHBOARD_VIEW"));

        ShopFloorService sf = mock(ShopFloorService.class);
        VendorDashboardService vd = mock(VendorDashboardService.class);
        QualityDashboardService qd = mock(QualityDashboardService.class);
        ScProgressDashboardService sp = mock(ScProgressDashboardService.class);

        DashboardFilter filter = new DashboardFilter(null, null, null, null, null, null);
        AuthenticatedUser u1 = new AuthenticatedUser(pm1, "PM1", List.of("PM"), false);
        AuthenticatedUser u2 = new AuthenticatedUser(pm2, "PM2", List.of("PM"), false);

        when(sf.getShopFloorStatus(u1, filter)).thenReturn(new ShopFloorResponse(5, Map.of(), 0, List.of(), List.of(), List.of(), new TurnaroundSummary(0, null)));
        when(sf.getShopFloorStatus(u2, filter)).thenReturn(new ShopFloorResponse(9, Map.of(), 0, List.of(), List.of(), List.of(), new TurnaroundSummary(0, null)));
        when(vd.getVendorStatus(u1, filter, 50, 0)).thenReturn(new VendorDashboardResponse(2, 0, 0, 0, List.of(), List.of(), List.of(), List.of()));
        when(vd.getVendorStatus(u2, filter, 50, 0)).thenReturn(new VendorDashboardResponse(4, 0, 0, 0, List.of(), List.of(), List.of(), List.of()));
        when(qd.getQualityStatus(u1, filter, 50, 0)).thenReturn(new QualityDashboardResponse(1, 0, 0, 0, List.of(), List.of(), List.of(), List.of()));
        when(qd.getQualityStatus(u2, filter, 50, 0)).thenReturn(new QualityDashboardResponse(3, 0, 0, 0, List.of(), List.of(), List.of(), List.of()));
        when(sp.getScProgress(u1, filter, 50, 0)).thenReturn(new ScProgressDashboardResponse(1, 0, 0, 0, List.of(), List.of(), List.of(), new ReadinessSummary(0, 0, 0, List.of(), List.of(), List.of())));
        when(sp.getScProgress(u2, filter, 50, 0)).thenReturn(new ScProgressDashboardResponse(2, 0, 0, 0, List.of(), List.of(), List.of(), new ReadinessSummary(0, 0, 0, List.of(), List.of(), List.of())));

        DashboardSummaryService service = new DashboardSummaryService(
                new DashboardScopeResolver(new PermissionService(permRepo)),
                new DashboardCacheService(),
                sf, vd, qd, sp, mock(PieceReadPort.class), mock(DashboardShopFloorRepository.class));

        var r1 = service.getSummary(u1, filter, 50, 0, false);
        var r1Cached = service.getSummary(u1, filter, 50, 0, false);
        var r2 = service.getSummary(u2, filter, 50, 0, false);

        assertEquals(5, r1.shopFloor().totalActivePieces());
        assertEquals(5, r1Cached.shopFloor().totalActivePieces());
        assertEquals(9, r2.shopFloor().totalActivePieces());
        verify(sf, times(1)).getShopFloorStatus(u1, filter);
        verify(sf, times(1)).getShopFloorStatus(u2, filter);
    }

    @Test
    void operatorIsNeverCachedAndRefreshRequiresPmOrAdmin() {
        UUID opId = UUID.randomUUID();
        PermissionRepository permRepo = mock(PermissionRepository.class);
        when(permRepo.findUserOverrides(opId)).thenReturn(Map.of());
        when(permRepo.findRolePermissions(opId)).thenReturn(Set.of("DASHBOARD_VIEW"));

        ShopFloorService sf = mock(ShopFloorService.class);
        DashboardFilter filter = new DashboardFilter(null, null, null, null, null, null);
        AuthenticatedUser op = new AuthenticatedUser(opId, "OP1", List.of("OPERATOR"), false);
        when(sf.getShopFloorStatus(op, filter)).thenReturn(new ShopFloorResponse(1, Map.of(), 0, List.of(), List.of(), List.of(), new TurnaroundSummary(0, null)));

        DashboardSummaryService service = new DashboardSummaryService(
                new DashboardScopeResolver(new PermissionService(permRepo)),
                new DashboardCacheService(),
                sf, mock(VendorDashboardService.class), mock(QualityDashboardService.class),
                mock(ScProgressDashboardService.class), mock(PieceReadPort.class), mock(DashboardShopFloorRepository.class));

        var r1 = service.getSummary(op, filter, 50, 0, false);
        service.getSummary(op, filter, 50, 0, false);
        assertNull(r1.vendor());
        verify(sf, times(2)).getShopFloorStatus(op, filter);

        assertThrows(AccessDeniedException.class, () -> service.getSummary(op, filter, 50, 0, true));
    }
}
