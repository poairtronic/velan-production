package com.velan.production.iam.internal.application;

import com.velan.production.iam.api.CreateUserRequest;
import com.velan.production.iam.api.PasswordResetResponse;
import com.velan.production.iam.api.UpdateUserRequest;
import com.velan.production.iam.api.UserCreatedResponse;
import com.velan.production.iam.api.UserDetailResponse;
import com.velan.production.iam.api.UserDirectoryStatsResponse;
import com.velan.production.iam.internal.domain.AuthRepository;
import com.velan.production.iam.internal.domain.DepartmentRecord;
import com.velan.production.iam.internal.domain.DepartmentRepository;
import com.velan.production.iam.internal.domain.PermissionEffect;
import com.velan.production.iam.internal.domain.SectionRecord;
import com.velan.production.iam.internal.domain.SectionRepository;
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
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.PasswordPolicy;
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
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserManagementServiceTests {

    private static final Instant NOW = Instant.parse("2026-11-30T07:00:00Z");

    @Mock
    private UserRepository userRepository;
    @Mock
    private DepartmentRepository departmentRepository;
    @Mock
    private SectionRepository sectionRepository;
    @Mock
    private AuthRepository authRepository;
    @Mock
    private UserAccessRepository userAccessRepository;
    @Mock
    private UserPageAccessRepository userPageAccessRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private AuditService auditService;

    private final PasswordPolicy passwordPolicy = new PasswordPolicy();
    private UserManagementService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        ObjectProvider<UserPageAccessRepository> pageAccessProvider = mock(ObjectProvider.class);
        when(pageAccessProvider.getIfAvailable()).thenReturn(userPageAccessRepository);
        service = new UserManagementService(
                userRepository, departmentRepository, sectionRepository, authRepository,
                userAccessRepository, pageAccessProvider, passwordPolicy, passwordEncoder, auditService, clockProvider);
    }

    @Test
    void createUserGeneratesCompliantPasswordHashesAndAuditsWithoutSecret() {
        UUID actorId = UUID.randomUUID();
        UUID deptId = UUID.randomUUID();
        UUID secId = UUID.randomUUID();
        UUID roleId = UUID.randomUUID();

        when(userRepository.existsByNormalizedLogin("op.one")).thenReturn(false);
        when(userRepository.existsByEmployeeId("EMP-1", null)).thenReturn(false);
        when(departmentRepository.findById(deptId))
                .thenReturn(Optional.of(new DepartmentRecord(deptId, "PROD", "Production", true, NOW, NOW)));
        when(userRepository.findRoleIdByName("OPERATOR")).thenReturn(Optional.of(roleId));
        when(sectionRepository.findById(secId))
                .thenReturn(Optional.of(new SectionRecord(secId, "CNC", "CNC", true, NOW, NOW)));
        when(passwordEncoder.encode(any())).thenReturn("$2a$12$hashed");
        when(userRepository.findDetailById(any()))
                .thenAnswer(inv -> Optional.of(sampleDetail(
                        inv.getArgument(0), "op.one", "EMP-1", deptId, "OPERATOR", true, List.of(secId))));

        UserCreatedResponse response = service.create(
                new CreateUserRequest("Op One", "EMP-1", deptId, null, "op@velan.test", "op.one", "OPERATOR", List.of(secId)),
                actorId);

        assertNotNull(response.temporaryPassword());
        assertTrue(passwordPolicy.validate(response.temporaryPassword(), "op.one", "EMP-1", null).isEmpty());
        assertEquals("OPERATOR", response.user().role());

        ArgumentCaptor<AuditEvent> captor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(auditService).record(captor.capture());
        assertEquals(AuditAction.CREATE, captor.getValue().action());
        assertFalse(captor.getValue().newValue().toString().contains(response.temporaryPassword()));
        assertFalse(captor.getValue().newValue().toString().contains("$2a$12$hashed"));
    }

    @Test
    void createRejectsDuplicateLoginEmployeeIdInactiveDepartmentAndSectionsForNonOperatorQc() {
        UUID actorId = UUID.randomUUID();
        UUID deptId = UUID.randomUUID();
        UUID secId = UUID.randomUUID();

        when(userRepository.existsByNormalizedLogin("dup")).thenReturn(true);
        assertThrows(ConflictException.class, () -> service.create(
                new CreateUserRequest("A", "E1", deptId, null, null, "DUP", "PM", null), actorId));

        when(userRepository.existsByNormalizedLogin("u1")).thenReturn(false);
        when(userRepository.existsByEmployeeId("E1", null)).thenReturn(true);
        assertThrows(ConflictException.class, () -> service.create(
                new CreateUserRequest("A", "E1", deptId, null, null, "u1", "PM", null), actorId));

        when(userRepository.existsByEmployeeId("E1", null)).thenReturn(false);
        when(departmentRepository.findById(deptId))
                .thenReturn(Optional.of(new DepartmentRecord(deptId, "D", "D", false, NOW, NOW)));
        assertThrows(ValidationException.class, () -> service.create(
                new CreateUserRequest("A", "E1", deptId, null, null, "u1", "PM", null), actorId));

        when(departmentRepository.findById(deptId))
                .thenReturn(Optional.of(new DepartmentRecord(deptId, "D", "D", true, NOW, NOW)));
        when(userRepository.findRoleIdByName("PM")).thenReturn(Optional.of(UUID.randomUUID()));
        assertThrows(ValidationException.class, () -> service.create(
                new CreateUserRequest("A", "E1", deptId, null, null, "u1", "PM", List.of(secId)), actorId));
    }

    @Test
    void updateRejectsLoginChange() {
        UUID id = UUID.randomUUID();
        UUID deptId = UUID.randomUUID();
        when(userRepository.findDetailById(id))
                .thenReturn(Optional.of(sampleDetail(id, "op.one", "EMP-1", deptId, "OPERATOR", true, List.of())));

        ValidationException ex = assertThrows(ValidationException.class, () -> service.update(
                id, new UpdateUserRequest("Op One", "EMP-1", deptId, null, null, "op.two")));
        assertEquals(ErrorCode.ERR_VALIDATION, ex.getErrorCode());
    }

    @Test
    void statusDeactivationEnforcesSelfAndLastAdminProtectionAndRevokesTokens() {
        UUID adminId = UUID.randomUUID();
        UUID otherAdminId = UUID.randomUUID();
        UUID deptId = UUID.randomUUID();

        when(userRepository.findDetailById(adminId))
                .thenReturn(Optional.of(sampleDetail(adminId, "admin1", "E-A1", deptId, "ADMIN", true, List.of())));
        assertThrows(ConflictException.class, () -> service.updateStatus(adminId, false, "self", adminId));

        when(userRepository.findDetailById(otherAdminId))
                .thenReturn(Optional.of(sampleDetail(otherAdminId, "admin2", "E-A2", deptId, "ADMIN", true, List.of())));
        when(userRepository.countActiveAdmins()).thenReturn(1L);
        assertThrows(ConflictException.class, () -> service.updateStatus(otherAdminId, false, "last", adminId));

        when(userRepository.countActiveAdmins()).thenReturn(2L);
        when(userRepository.findDetailById(otherAdminId))
                .thenReturn(Optional.of(sampleDetail(otherAdminId, "admin2", "E-A2", deptId, "ADMIN", true, List.of())))
                .thenReturn(Optional.of(sampleDetail(otherAdminId, "admin2", "E-A2", deptId, "ADMIN", false, List.of())));

        UserDetailResponse res = service.updateStatus(otherAdminId, false, "left", adminId);
        assertFalse(res.active());
        verify(authRepository).revokeAllUserTokens(otherAdminId, NOW);
    }

    @Test
    void resetPasswordBlocksSelfResetAndRevokesTokensOnTarget() {
        UUID actorId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        UUID deptId = UUID.randomUUID();

        when(userRepository.findDetailById(actorId))
                .thenReturn(Optional.of(sampleDetail(actorId, "admin1", "E-A1", deptId, "ADMIN", true, List.of())));
        assertThrows(ConflictException.class, () -> service.resetPassword(actorId, "self", actorId));

        when(userRepository.findDetailById(targetId))
                .thenReturn(Optional.of(sampleDetail(targetId, "op1", "E-1", deptId, "OPERATOR", true, List.of())));
        when(passwordEncoder.encode(any())).thenReturn("$2a$12$newhash");

        PasswordResetResponse res = service.resetPassword(targetId, "forgot", actorId);
        assertTrue(passwordPolicy.validate(res.temporaryPassword(), "op1", "E-1", null).isEmpty());
        verify(userRepository).resetPassword(targetId, "$2a$12$newhash", NOW);
        verify(authRepository).revokeAllUserTokens(targetId, NOW);
    }

    @Test
    void unlockClearsLockoutAndAudits() {
        UUID id = UUID.randomUUID();
        UUID deptId = UUID.randomUUID();
        when(userRepository.findDetailById(id))
                .thenReturn(Optional.of(new UserDetailRecord(
                        id, "Op", "E-1", "op1", null, null, true,
                        new DepartmentRecord(deptId, "P", "P", true, NOW, NOW),
                        "OPERATOR", List.of(), false, 5, NOW.plusSeconds(600), null, null, NOW, NOW)))
                .thenReturn(Optional.of(sampleDetail(id, "op1", "E-1", deptId, "OPERATOR", true, List.of())));

        UserDetailResponse res = service.unlock(id, "verified");
        assertEquals(0, res.failedLoginCount());
        verify(userRepository).clearLockout(id, NOW);
        verify(auditService).record(any());
    }

    @Test
    void roleChangeRevokesTokensClearsSectionsWhenLeavingOperatorQcAndProtectsLastAdmin() {
        UUID actorId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID deptId = UUID.randomUUID();
        UUID secId = UUID.randomUUID();
        UUID pmRoleId = UUID.randomUUID();

        when(userRepository.findDetailById(userId))
                .thenReturn(Optional.of(sampleDetail(userId, "op1", "E-1", deptId, "OPERATOR", true, List.of(secId))))
                .thenReturn(Optional.of(sampleDetail(userId, "op1", "E-1", deptId, "PM", true, List.of())));
        when(userRepository.findRoleIdByName("PM")).thenReturn(Optional.of(pmRoleId));
        when(userAccessRepository.findOverridesByUserId(userId)).thenReturn(List.of(
                new UserOverrideRecord(UUID.randomUUID(), userId, "REPORTS_VIEW",
                        PermissionEffect.DENY, "restricted", actorId, NOW)));
        when(userPageAccessRepository.findByUserId(userId)).thenReturn(List.of(
                new UserPageAccessRecord(userId, "REPORTS", PageAccessLevel.VIEW, "temp", actorId, NOW)));

        UserDetailResponse res = service.updateRole(userId, "PM", "promoted", actorId);
        assertEquals("PM", res.role());
        assertTrue(res.sections().isEmpty());
        verify(authRepository).revokeAllUserTokens(userId, NOW);
        verify(userRepository).replaceUserSections(userId, List.of(), NOW);
        verify(userAccessRepository).deleteAllOverrides(userId);
        verify(userPageAccessRepository).deleteAllByUserId(userId);
        verify(auditService, times(4)).record(any());

        UUID adminId = UUID.randomUUID();
        when(userRepository.findDetailById(adminId))
                .thenReturn(Optional.of(sampleDetail(adminId, "admin1", "E-A1", deptId, "ADMIN", true, List.of())));
        when(userRepository.countActiveAdmins()).thenReturn(1L);
        assertThrows(ConflictException.class, () -> service.updateRole(adminId, "PM", "demote", actorId));
    }

    @Test
    void updateSectionsRejectsNonOperatorOrQc() {
        UUID id = UUID.randomUUID();
        UUID deptId = UUID.randomUUID();
        when(userRepository.findDetailById(id))
                .thenReturn(Optional.of(sampleDetail(id, "des1", "E-D1", deptId, "DESIGNER", true, List.of())));

        assertThrows(ValidationException.class, () -> service.updateSections(id, List.of(UUID.randomUUID()), "test"));
    }

    @Test
    void softDeleteBlocksSelfAndLastAdminRevokesTokensAndAudits() {
        UUID actorId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        UUID deptId = UUID.randomUUID();

        when(userRepository.findDetailById(actorId))
                .thenReturn(Optional.of(sampleDetail(actorId, "admin1", "E-A1", deptId, "ADMIN", true, List.of())));
        assertThrows(ConflictException.class, () -> service.softDelete(actorId, "self", actorId));

        when(userRepository.findDetailById(targetId))
                .thenReturn(Optional.of(sampleDetail(targetId, "admin2", "E-A2", deptId, "ADMIN", true, List.of())));
        when(userRepository.countActiveAdmins()).thenReturn(1L);
        assertThrows(ConflictException.class, () -> service.softDelete(targetId, "last", actorId));

        when(userRepository.countActiveAdmins()).thenReturn(2L);
        service.softDelete(targetId, "offboarded", actorId);
        verify(userRepository).softDelete(targetId, actorId, NOW);
        verify(authRepository).revokeAllUserTokens(targetId, NOW);
        ArgumentCaptor<AuditEvent> captor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(auditService).record(captor.capture());
        assertEquals(AuditAction.DELETE, captor.getValue().action());
        assertEquals("offboarded", captor.getValue().reason());
    }

    @Test
    void getDirectoryStatsMapsRepositoryCounts() {
        when(userRepository.countDirectoryStats(NOW))
                .thenReturn(new UserRepository.DirectoryStats(12L, 9L, 3L, 1L));
        UserDirectoryStatsResponse stats = service.getDirectoryStats();
        assertEquals(12L, stats.total());
        assertEquals(9L, stats.active());
        assertEquals(3L, stats.inactive());
        assertEquals(1L, stats.locked());
    }

    private static UserDetailRecord sampleDetail(
            UUID id, String login, String empId, UUID deptId, String role, boolean active, List<UUID> sectionIds) {
        List<SectionRecord> sections = sectionIds.stream()
                .map(sid -> new SectionRecord(sid, "S", "Sec", true, NOW, NOW))
                .toList();
        return new UserDetailRecord(
                id, "Name", empId, login, null, null, active,
                new DepartmentRecord(deptId, "PROD", "Production", true, NOW, NOW),
                role, sections, true, 0, null, null, null, NOW, NOW);
    }
}
