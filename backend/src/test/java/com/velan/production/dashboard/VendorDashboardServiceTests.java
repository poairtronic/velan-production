package com.velan.production.dashboard;

import com.velan.production.dashboard.VendorDashboardDtos.AttentionItem;
import com.velan.production.dashboard.VendorDashboardDtos.ReturnAwaitingQcItem;
import com.velan.production.dashboard.VendorDashboardDtos.VendorDcItem;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VendorDashboardServiceTests {

    @Test
    void designerAndOperatorAreDenied() {
        UUID userId = UUID.randomUUID();
        PermissionRepository permRepo = mock(PermissionRepository.class);
        when(permRepo.findUserOverrides(userId)).thenReturn(Map.of());
        when(permRepo.findRolePermissions(userId)).thenReturn(Set.of("DASHBOARD_VIEW"));

        VendorDashboardService service = new VendorDashboardService(
                new DashboardScopeResolver(new PermissionService(permRepo)),
                mock(DashboardVendorRepository.class));
        DashboardFilter filter = new DashboardFilter(null, null, null, null, null, null);

        assertThrows(AccessDeniedException.class,
                () -> service.getVendorStatus(new AuthenticatedUser(userId, "D1", List.of("DESIGNER"), false), filter, 50, 0));
        assertThrows(AccessDeniedException.class,
                () -> service.getVendorStatus(new AuthenticatedUser(userId, "O1", List.of("OPERATOR"), false), filter, 50, 0));
    }

    @Test
    void qcSeesOnlyReturnsAwaitingQc() {
        UUID userId = UUID.randomUUID();
        PermissionRepository permRepo = mock(PermissionRepository.class);
        when(permRepo.findUserOverrides(userId)).thenReturn(Map.of());
        when(permRepo.findRolePermissions(userId)).thenReturn(Set.of("DASHBOARD_VIEW"));

        DashboardVendorRepository repo = mock(DashboardVendorRepository.class);
        DashboardFilter filter = new DashboardFilter(null, null, null, null, null, null);
        when(repo.findReturnsAwaitingQc(filter, 50, 0)).thenReturn(List.of(
                new ReturnAwaitingQcItem(UUID.randomUUID(), UUID.randomUUID(), "SN-1", UUID.randomUUID(),
                        "SC-1", UUID.randomUUID(), "Valve", UUID.randomUUID(), "COAT", UUID.randomUUID(), "DC-1", "QC_PENDING")));

        VendorDashboardService service = new VendorDashboardService(
                new DashboardScopeResolver(new PermissionService(permRepo)), repo);
        var res = service.getVendorStatus(new AuthenticatedUser(userId, "QC1", List.of("QC"), false), filter, 50, 0);

        assertEquals(1, res.totalReturnsAwaitingQc());
        assertTrue(res.atVendorItems().isEmpty());
        assertTrue(res.attentionItems().isEmpty());
    }
}
