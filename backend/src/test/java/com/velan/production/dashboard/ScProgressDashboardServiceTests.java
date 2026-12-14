package com.velan.production.dashboard;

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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ScProgressDashboardServiceTests {

    @Test
    void qcAndOperatorAreDenied() {
        UUID userId = UUID.randomUUID();
        PermissionRepository permRepo = mock(PermissionRepository.class);
        when(permRepo.findUserOverrides(userId)).thenReturn(Map.of());
        when(permRepo.findRolePermissions(userId)).thenReturn(Set.of("DASHBOARD_VIEW"));

        ScProgressDashboardService service = new ScProgressDashboardService(
                new DashboardScopeResolver(new PermissionService(permRepo)),
                mock(DashboardScProgressRepository.class));
        DashboardFilter filter = new DashboardFilter(null, null, null, null, null, null);

        assertThrows(AccessDeniedException.class,
                () -> service.getScProgress(new AuthenticatedUser(userId, "QC1", List.of("QC"), false), filter, 50, 0));
        assertThrows(AccessDeniedException.class,
                () -> service.getScProgress(new AuthenticatedUser(userId, "OP1", List.of("OPERATOR"), false), filter, 50, 0));
    }

    @Test
    void designerCanViewScProgressAndReadiness() {
        UUID userId = UUID.randomUUID();
        PermissionRepository permRepo = mock(PermissionRepository.class);
        when(permRepo.findUserOverrides(userId)).thenReturn(Map.of());
        when(permRepo.findRolePermissions(userId)).thenReturn(Set.of("DASHBOARD_VIEW"));

        DashboardScProgressRepository repo = mock(DashboardScProgressRepository.class);
        ScProgressDashboardService service = new ScProgressDashboardService(
                new DashboardScopeResolver(new PermissionService(permRepo)), repo);
        DashboardFilter filter = new DashboardFilter(null, null, null, null, null, null);

        var res = service.getScProgress(new AuthenticatedUser(userId, "DES1", List.of("DESIGNER"), false), filter, 50, 0);
        assertEquals(0, res.totalActiveScs());
        assertEquals(0, res.readiness().missingTemplateCount());
    }
}
