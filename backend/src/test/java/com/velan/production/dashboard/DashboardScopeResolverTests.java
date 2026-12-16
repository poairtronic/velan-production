package com.velan.production.dashboard;

import com.velan.production.dashboard.domain.DashboardSection;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.PermissionService;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DashboardScopeResolverTests {

    static Stream<Arguments> roleSectionMatrix() {
        Set<DashboardSection> full = Set.of(
                DashboardSection.SHOP_FLOOR,
                DashboardSection.VENDOR,
                DashboardSection.QUALITY,
                DashboardSection.SC_PROGRESS);
        return Stream.of(
                Arguments.of("ADMIN", full),
                Arguments.of("PM", full),
                Arguments.of("MANAGEMENT", full),
                Arguments.of("QC", Set.of(DashboardSection.QUALITY, DashboardSection.SHOP_FLOOR, DashboardSection.VENDOR)),
                Arguments.of("OPERATOR", Set.of(DashboardSection.OPERATOR_WORK)),
                Arguments.of("DESIGNER", Set.of(DashboardSection.SC_PROGRESS, DashboardSection.DESIGNER_READINESS))
        );
    }

    @ParameterizedTest
    @MethodSource("roleSectionMatrix")
    void resolvesExactSectionsForEachRole(String role, Set<DashboardSection> expected) {
        UUID userId = UUID.randomUUID();
        PermissionRepository repo = mock(PermissionRepository.class);
        when(repo.findUserOverrides(userId)).thenReturn(Map.of());
        when(repo.findRolePermissions(userId)).thenReturn(Set.of("DASHBOARD_VIEW"));

        DashboardScopeResolver resolver = new DashboardScopeResolver(new PermissionService(repo));
        AuthenticatedUser user = new AuthenticatedUser(userId, "EMP-1", List.of(role), false);

        assertEquals(expected, resolver.resolveSections(user));
    }

    @Test
    void perUserDenyOverrideBlocksAllSections() {
        UUID userId = UUID.randomUUID();
        PermissionRepository repo = mock(PermissionRepository.class);
        when(repo.findUserOverrides(userId)).thenReturn(Map.of("DASHBOARD_VIEW", "DENY"));
        when(repo.findRolePermissions(userId)).thenReturn(Set.of("DASHBOARD_VIEW"));

        DashboardScopeResolver resolver = new DashboardScopeResolver(new PermissionService(repo));
        AuthenticatedUser user = new AuthenticatedUser(userId, "EMP-2", List.of("PM"), false);

        assertTrue(resolver.resolveSections(user).isEmpty());
    }

    @Test
    void systemDailyReportPrincipalResolvesFullPlantSectionsWithoutDbUserRow() {
        UUID systemId = UUID.nameUUIDFromBytes("system-daily-report".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        PermissionRepository repo = mock(PermissionRepository.class);
        when(repo.findUserOverrides(systemId)).thenReturn(Map.of());
        when(repo.findRolePermissions(systemId)).thenReturn(Set.of());

        DashboardScopeResolver resolver = new DashboardScopeResolver(new PermissionService(repo));
        AuthenticatedUser systemMgmt = new AuthenticatedUser(systemId, "system-daily-report", List.of("MANAGEMENT"), false);

        assertEquals(
                Set.of(DashboardSection.SHOP_FLOOR, DashboardSection.VENDOR, DashboardSection.QUALITY, DashboardSection.SC_PROGRESS),
                resolver.resolveSections(systemMgmt));
    }
}
