package com.velan.production.dashboard;

import com.velan.production.dashboard.ShopFloorAggregator.ActivePieceOpRow;
import com.velan.production.dashboard.ShopFloorDtos.MachineLoadRow;
import com.velan.production.dashboard.ShopFloorDtos.OperatorLoadRow;
import com.velan.production.dashboard.ShopFloorDtos.TurnaroundSummary;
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
import static org.junit.jupiter.api.Assertions.assertTrue;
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

    @Test
    void qcSeesOnlyQcPendingAndQcInProgressWithNoLoadsOrTurnaround() {
        UUID userId = UUID.randomUUID();
        PermissionRepository permRepo = mock(PermissionRepository.class);
        when(permRepo.findUserOverrides(userId)).thenReturn(Map.of());
        when(permRepo.findRolePermissions(userId)).thenReturn(Set.of("DASHBOARD_VIEW"));

        DashboardShopFloorRepository repo = mock(DashboardShopFloorRepository.class);
        DashboardFilter filter = new DashboardFilter(null, null, null, null, null, null);
        UUID op1 = UUID.randomUUID();
        UUID step1 = UUID.randomUUID();
        UUID prod = UUID.randomUUID();
        when(repo.findActivePiecesWithOperations(filter)).thenReturn(List.of(
                new ActivePieceOpRow(UUID.randomUUID(), "IN_PRODUCTION", prod, step1, 1, op1, "OP1", "Turn", "IN_HOUSE", "OPENED", null),
                new ActivePieceOpRow(UUID.randomUUID(), "IN_PRODUCTION", prod, step1, 1, op1, "OP1", "Turn", "IN_HOUSE", "QC_PENDING", null),
                new ActivePieceOpRow(UUID.randomUUID(), "IN_PRODUCTION", prod, step1, 1, op1, "OP1", "Turn", "IN_HOUSE", "QC_IN_PROGRESS", null)
        ));

        ShopFloorService service = new ShopFloorService(
                new DashboardScopeResolver(new PermissionService(permRepo)), repo, new ShopFloorAggregator());
        AuthenticatedUser qc = new AuthenticatedUser(userId, "QC-1", List.of("QC"), false);

        var res = service.getShopFloorStatus(qc, filter);
        assertEquals(2L, res.totalActivePieces());
        assertTrue(res.machineLoads().isEmpty());
        assertTrue(res.operatorLoads().isEmpty());
        assertNull(res.turnaround().averageMinutes());
    }

    @Test
    void operatorSeesOnlyOwnScheduledWorkLoadAndTurnaround() {
        UUID opUser = UUID.randomUUID();
        UUID otherUser = UUID.randomUUID();
        PermissionRepository permRepo = mock(PermissionRepository.class);
        when(permRepo.findUserOverrides(opUser)).thenReturn(Map.of());
        when(permRepo.findRolePermissions(opUser)).thenReturn(Set.of("DASHBOARD_VIEW"));

        DashboardShopFloorRepository repo = mock(DashboardShopFloorRepository.class);
        DashboardFilter filter = new DashboardFilter(null, null, null, null, null, null);
        UUID op1 = UUID.randomUUID();
        UUID step1 = UUID.randomUUID();
        UUID prod = UUID.randomUUID();
        when(repo.findActivePiecesWithOperations(filter)).thenReturn(List.of(
                new ActivePieceOpRow(UUID.randomUUID(), "IN_PRODUCTION", prod, step1, 1, op1, "OP1", "Turn", "IN_HOUSE", "PENDING", opUser),
                new ActivePieceOpRow(UUID.randomUUID(), "IN_PRODUCTION", prod, step1, 1, op1, "OP1", "Turn", "IN_HOUSE", "PENDING", otherUser)
        ));
        when(repo.findOperatorLoads(filter, opUser)).thenReturn(List.of(new OperatorLoadRow(opUser, "Op", 1, 0, 1)));
        when(repo.findTurnaroundSummary(filter, opUser)).thenReturn(new TurnaroundSummary(1, 12.5));

        ShopFloorService service = new ShopFloorService(
                new DashboardScopeResolver(new PermissionService(permRepo)), repo, new ShopFloorAggregator());
        AuthenticatedUser operator = new AuthenticatedUser(opUser, "OP-1", List.of("OPERATOR"), false);

        var res = service.getShopFloorStatus(operator, filter);
        assertEquals(1L, res.totalActivePieces());
        assertTrue(res.machineLoads().isEmpty());
        assertEquals(1, res.operatorLoads().size());
        assertEquals(12.5, res.turnaround().averageMinutes());
    }
}
