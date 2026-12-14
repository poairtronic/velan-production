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

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ShopFloorServiceTests {

    @Test
    void designerReceives403AccessDenied() {
        UUID userId = UUID.randomUUID();
        PermissionRepository permRepo = mock(PermissionRepository.class);
        when(permRepo.findUserOverrides(userId)).thenReturn(Map.of());
        when(permRepo.findRolePermissions(userId)).thenReturn(Set.of("DASHBOARD_VIEW"));

        DashboardScopeResolver resolver = new DashboardScopeResolver(new PermissionService(permRepo));
        ShopFloorService service = new ShopFloorService(
                resolver, mock(DashboardShopFloorRepository.class), new ShopFloorAggregator());

        AuthenticatedUser designer = new AuthenticatedUser(userId, "DES-1", List.of("DESIGNER"), false);
        DashboardFilter filter = new DashboardFilter(null, null, null, null, null, null);

        assertThrows(AccessDeniedException.class, () -> service.getShopFloorStatus(designer, filter));
    }
}
