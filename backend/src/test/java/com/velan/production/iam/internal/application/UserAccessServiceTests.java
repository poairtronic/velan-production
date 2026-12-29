package com.velan.production.iam.internal.application;

import com.velan.production.iam.api.domain.ModuleAccessState;
import com.velan.production.iam.api.domain.ModuleTargetState;
import com.velan.production.iam.api.domain.PermissionSource;
import com.velan.production.iam.api.UpdateUserPageAccessRequest;
import com.velan.production.iam.api.UserAccessResponse;
import com.velan.production.iam.api.UserPageAccessResponse;
import com.velan.production.iam.internal.domain.DepartmentRecord;
import com.velan.production.iam.internal.domain.PermissionEffect;
import com.velan.production.iam.internal.domain.RoleRecord;
import com.velan.production.iam.internal.domain.RoleRepository;
import com.velan.production.iam.internal.domain.UserAccessRepository;
import com.velan.production.iam.internal.domain.UserDetailRecord;
import com.velan.production.iam.internal.domain.UserOverrideRecord;
import com.velan.production.iam.internal.domain.UserPageAccessRecord;
import com.velan.production.iam.internal.domain.UserPageAccessRepository;
import com.velan.production.iam.internal.domain.UserRepository;
import com.velan.production.shared.security.domain.PageAccessLevel;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserAccessServiceTests {

    private static final Instant NOW = Instant.parse("2026-11-30T07:30:00Z");

    @Mock
    private UserRepository userRepository;
    @Mock
    private RoleRepository roleRepository;
    @Mock
    private UserAccessRepository userAccessRepository;
    @Mock
    private UserPageAccessRepository userPageAccessRepository;
    @Mock
    private PermissionService permissionService;
    @Mock
    private AuditService auditService;

    private UserAccessService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        ObjectProvider<UserPageAccessRepository> pageAccessProvider = mock(ObjectProvider.class);
        when(pageAccessProvider.getIfAvailable()).thenReturn(userPageAccessRepository);
        service = new UserAccessService(
                userRepository, roleRepository, userAccessRepository, pageAccessProvider,
                permissionService, auditService, clockProvider);
    }

    @Test
    void getUserAccessComputesRoleDefaultAllowDenyAndMixedStates() {
        UUID userId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID roleId = UUID.randomUUID();

        when(userRepository.findDetailById(userId)).thenReturn(Optional.of(sampleUser(userId, "OPERATOR", true)));
        when(roleRepository.findRoleByName("OPERATOR"))
                .thenReturn(Optional.of(new RoleRecord(roleId, "OPERATOR", "Op", NOW, 2)));
        when(roleRepository.findPermissionsByRoleId(roleId))
                .thenReturn(List.of("VIEW_APP_DATA", "OPERATOR_MEASUREMENTS_WRITE"));
        when(userAccessRepository.findOverridesByUserId(userId)).thenReturn(List.of(
                new UserOverrideRecord(UUID.randomUUID(), userId, "QC_MEASUREMENTS_WRITE",
                        PermissionEffect.ALLOW, "backup", adminId, NOW),
                new UserOverrideRecord(UUID.randomUUID(), userId, "REPORTS_VIEW",
                        PermissionEffect.DENY, "no reports", adminId, NOW),
                new UserOverrideRecord(UUID.randomUUID(), userId, "DASHBOARD_VIEW",
                        PermissionEffect.DENY, "no dashboard", adminId, NOW)));

        UserAccessResponse response = service.getUserAccess(userId);

        var appCore = findModule(response, "APP_CORE");
        assertEquals(ModuleAccessState.ROLE_DEFAULT, appCore.state());
        assertTrue(appCore.permissions().getFirst().effective());
        assertEquals(PermissionSource.ROLE, appCore.permissions().getFirst().source());

        var quality = findModule(response, "QUALITY");
        assertEquals(ModuleAccessState.MIXED, quality.state());

        var reports = findModule(response, "REPORTS_DASHBOARD");
        assertEquals(ModuleAccessState.DENY, reports.state());
        assertFalse(reports.permissions().getFirst().effective());
        assertEquals(PermissionSource.OVERRIDE_DENY, reports.permissions().getFirst().source());
    }

    @Test
    void updateModuleAccessUpsertsDeletesAndWritesOneAuditRow() {
        UUID userId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        AuthenticatedUser admin = new AuthenticatedUser(adminId, "ADM-1", List.of("ADMIN"), false);

        when(userRepository.findDetailById(userId)).thenReturn(Optional.of(sampleUser(userId, "OPERATOR", true)));
        when(roleRepository.findRoleByName("OPERATOR")).thenReturn(Optional.empty());
        when(userAccessRepository.findOverridesByUserId(userId)).thenReturn(List.of());

        service.updateModuleAccess(userId, "QUALITY", ModuleTargetState.ALLOW, "Backup QC", admin);

        verify(userAccessRepository).upsertOverrides(
                eq(userId),
                eq(List.of("QC_MEASUREMENTS_WRITE", "QC_FLAG_RAISE", "QC_DISPOSITION_DECIDE", "REPLACEMENT_PIECE_RELEASE")),
                eq(PermissionEffect.ALLOW),
                eq("Backup QC"),
                eq(adminId),
                eq(NOW));
        ArgumentCaptor<AuditEvent> captor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(auditService).record(captor.capture());
        assertEquals(AuditAction.PERMISSION_OVERRIDE, captor.getValue().action());
        assertEquals("Backup QC", captor.getValue().reason());

        service.updateModuleAccess(userId, "QUALITY", ModuleTargetState.ROLE_DEFAULT, "Revert", admin);
        verify(userAccessRepository).deleteOverrides(
                eq(userId),
                eq(List.of("QC_MEASUREMENTS_WRITE", "QC_FLAG_RAISE", "QC_DISPOSITION_DECIDE", "REPLACEMENT_PIECE_RELEASE")));
    }

    @Test
    void protectionsBlockNonAdminSelfEditSelfGovernanceDenyAndLastAdminDeny() {
        UUID nonAdminId = UUID.randomUUID();
        AuthenticatedUser nonAdmin = new AuthenticatedUser(nonAdminId, "OP-1", List.of("OPERATOR"), false);
        when(userRepository.findDetailById(nonAdminId)).thenReturn(Optional.of(sampleUser(nonAdminId, "OPERATOR", true)));

        assertThrows(AccessDeniedException.class, () ->
                service.updateModuleAccess(nonAdminId, "QUALITY", ModuleTargetState.ALLOW, "self", nonAdmin));
        assertThrows(AccessDeniedException.class, () ->
                service.upsertPermissionOverride(nonAdminId, "QC_FLAG_RAISE", PermissionEffect.ALLOW, "self", nonAdmin));

        UUID adminId = UUID.randomUUID();
        AuthenticatedUser admin = new AuthenticatedUser(adminId, "ADM-1", List.of("ADMIN"), false);
        when(userRepository.findDetailById(adminId)).thenReturn(Optional.of(sampleUser(adminId, "ADMIN", true)));
        assertThrows(ConflictException.class, () ->
                service.updateModuleAccess(adminId, "ADMIN_GOVERNANCE", ModuleTargetState.DENY, "self", admin));
        assertThrows(ConflictException.class, () ->
                service.upsertPermissionOverride(adminId, "ROLE_PERMISSION_MANAGE", PermissionEffect.DENY, "self", admin));

        UUID otherAdminId = UUID.randomUUID();
        when(userRepository.findDetailById(otherAdminId)).thenReturn(Optional.of(sampleUser(otherAdminId, "ADMIN", true)));
        when(userRepository.countActiveAdmins()).thenReturn(1L);
        assertThrows(ConflictException.class, () ->
                service.upsertPermissionOverride(otherAdminId, "USER_LIFECYCLE_MANAGE", PermissionEffect.DENY, "last", admin));
    }

    @Test
    void unknownModuleOrPermissionReturnsNotFound() {
        UUID userId = UUID.randomUUID();
        AuthenticatedUser admin = new AuthenticatedUser(UUID.randomUUID(), "ADM-1", List.of("ADMIN"), false);

        assertThrows(NotFoundException.class, () ->
                service.updateModuleAccess(userId, "NO_SUCH_MODULE", ModuleTargetState.ALLOW, "x", admin));
        assertThrows(NotFoundException.class, () ->
                service.upsertPermissionOverride(userId, "NO_SUCH_PERM", PermissionEffect.ALLOW, "x", admin));
    }

    private static UserAccessResponse.ModuleAccessItem findModule(UserAccessResponse res, String code) {
        return res.modules().stream().filter(m -> m.module().equals(code)).findFirst().orElseThrow();
    }

    @Test
    void pageAccessReturnsDefaultsOverridesLocksAdminAndPinsProfile() {
        UUID userId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        AuthenticatedUser admin = new AuthenticatedUser(adminId, "ADM-1", List.of("ADMIN"), false);

        when(userRepository.findDetailById(userId)).thenReturn(Optional.of(sampleUser(userId, "OPERATOR", true)));
        when(userPageAccessRepository.findByUserId(userId)).thenReturn(List.of(
                new UserPageAccessRecord(userId, "REPORTS", PageAccessLevel.VIEW, "read reports", adminId, NOW)));

        UserPageAccessResponse res = service.getPageAccess(userId);
        assertFalse(res.lockedToFullAccess());
        var reports = res.groups().stream().flatMap(g -> g.pages().stream())
                .filter(p -> p.key().equals("REPORTS")).findFirst().orElseThrow();
        assertEquals("DENY", reports.defaultLevel());
        assertEquals("VIEW", reports.effectiveLevel());
        assertTrue(reports.customized());

        var myWork = res.groups().stream().flatMap(g -> g.pages().stream())
                .filter(p -> p.key().equals("MY_WORK")).findFirst().orElseThrow();
        assertEquals("FULL_ACCESS", myWork.defaultLevel());
        assertEquals("FULL_ACCESS", myWork.effectiveLevel());
        assertFalse(myWork.customized());

        // Sparse save: REPORTS=VIEW upserted, MY_WORK=FULL_ACCESS (matches default) deleted, PROFILE pinned deleted
        service.updatePageAccess(userId, new UpdateUserPageAccessRequest(List.of(
                new UpdateUserPageAccessRequest.PageAccessEntry("REPORTS", PageAccessLevel.VIEW),
                new UpdateUserPageAccessRequest.PageAccessEntry("MY_WORK", PageAccessLevel.FULL_ACCESS),
                new UpdateUserPageAccessRequest.PageAccessEntry("PROFILE", PageAccessLevel.DENY)),
                false, "custom access"), admin);

        verify(userPageAccessRepository).upsertAll(
                eq(userId),
                eq(List.of(new UserPageAccessRepository.PageAccessUpdate("REPORTS", PageAccessLevel.VIEW))),
                eq("custom access"),
                eq(adminId),
                eq(NOW));
        verify(userPageAccessRepository).deleteByKeys(eq(userId), eq(List.of("MY_WORK", "PROFILE")));

        // Reset to defaults
        service.updatePageAccess(userId, new UpdateUserPageAccessRequest(List.of(), true, "reset"), admin);
        verify(userPageAccessRepository).deleteAllByUserId(userId);

        // ADMIN is locked to full access
        UUID targetAdminId = UUID.randomUUID();
        when(userRepository.findDetailById(targetAdminId)).thenReturn(Optional.of(sampleUser(targetAdminId, "ADMIN", true)));
        assertThrows(ConflictException.class, () -> service.updatePageAccess(
                targetAdminId, new UpdateUserPageAccessRequest(List.of(), true, "nope"), admin));

        // Unknown page key
        assertThrows(NotFoundException.class, () -> service.updatePageAccess(
                userId,
                new UpdateUserPageAccessRequest(
                        List.of(new UpdateUserPageAccessRequest.PageAccessEntry("NO_SUCH_PAGE", PageAccessLevel.VIEW)),
                        false,
                        "bad"),
                admin));
    }

    private static UserDetailRecord sampleUser(UUID id, String role, boolean active) {
        return new UserDetailRecord(
                id, "User", "EMP", "user", null, null, active,
                new DepartmentRecord(UUID.randomUUID(), "PROD", "Prod", true, NOW, NOW),
                role, List.of(), false, 0, null, null, null, NOW, NOW);
    }
}
