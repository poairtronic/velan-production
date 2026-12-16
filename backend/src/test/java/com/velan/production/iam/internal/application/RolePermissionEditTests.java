package com.velan.production.iam.internal.application;

import com.velan.production.iam.api.RoleDetailResponse;
import com.velan.production.iam.internal.domain.RoleRecord;
import com.velan.production.iam.internal.domain.RoleRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RolePermissionEditTests {

    private static final AuthenticatedUser ACTOR = new AuthenticatedUser(
            UUID.randomUUID(), "admin", List.of("ADMIN"), false);

    @Test
    void adminRoleCannotBeEdited() {
        RoleRepository repo = mock(RoleRepository.class);
        RoleCatalogService service = new RoleCatalogService(repo, mock(AuditService.class));

        assertThrows(ValidationException.class, () ->
                service.updateRolePermission("ADMIN", "DASHBOARD_APP_VIEW", false, ACTOR));
    }

    @Test
    void unknownRoleReturnsNotFound() {
        RoleRepository repo = mock(RoleRepository.class);
        when(repo.findRoleByName("UNKNOWN_ROLE")).thenReturn(Optional.empty());
        RoleCatalogService service = new RoleCatalogService(repo, mock(AuditService.class));

        assertThrows(NotFoundException.class, () ->
                service.updateRolePermission("UNKNOWN_ROLE", "DASHBOARD_APP_VIEW", true, ACTOR));
    }

    @Test
    void unknownPermissionReturnsNotFound() {
        RoleRepository repo = mock(RoleRepository.class);
        UUID roleId = UUID.randomUUID();
        when(repo.findRoleByName("PM")).thenReturn(Optional.of(new RoleRecord(roleId, "PM", "PM", Instant.now(), 1)));
        RoleCatalogService service = new RoleCatalogService(repo, mock(AuditService.class));

        assertThrows(NotFoundException.class, () ->
                service.updateRolePermission("PM", "NON_EXISTENT_PERM", true, ACTOR));
    }

    @Test
    void idempotentRepeatDoesNotWriteAuditOrMutate() {
        RoleRepository repo = mock(RoleRepository.class);
        AuditService audit = mock(AuditService.class);
        UUID roleId = UUID.randomUUID();
        when(repo.findRoleByName("PM")).thenReturn(Optional.of(new RoleRecord(roleId, "PM", "PM", Instant.now(), 1)));
        when(repo.findPermissionsByRoleId(roleId)).thenReturn(List.of("DASHBOARD_APP_VIEW"));

        RoleCatalogService service = new RoleCatalogService(repo, audit);
        RoleDetailResponse res = service.updateRolePermission("PM", "DASHBOARD_APP_VIEW", true, ACTOR);

        assertEquals(List.of("DASHBOARD_APP_VIEW"), res.permissions());
        verify(repo, never()).grantPermission(any(), any());
        verify(audit, never()).record(any());
    }

    @Test
    void grantAndRevokeWriteAudit() {
        RoleRepository repo = mock(RoleRepository.class);
        AuditService audit = mock(AuditService.class);
        UUID roleId = UUID.randomUUID();
        when(repo.findRoleByName("OPERATOR")).thenReturn(Optional.of(new RoleRecord(roleId, "OPERATOR", "Op", Instant.now(), 0)));
        when(repo.findPermissionsByRoleId(roleId))
                .thenReturn(List.of())
                .thenReturn(List.of("DASHBOARD_APP_VIEW"));

        RoleCatalogService service = new RoleCatalogService(repo, audit);
        RoleDetailResponse res = service.updateRolePermission("OPERATOR", "DASHBOARD_APP_VIEW", true, ACTOR);

        assertEquals(List.of("DASHBOARD_APP_VIEW"), res.permissions());
        verify(repo).grantPermission(roleId, "DASHBOARD_APP_VIEW");
        verify(audit).record(any());
    }
}
