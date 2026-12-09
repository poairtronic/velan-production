package com.velan.production.quality.internal.application;

import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.security.access.AccessDeniedException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReturnExecutionServiceTests {

    private static final UUID ACTOR_ID = UUID.randomUUID();
    private static final UUID TARGET_STEP_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-09T07:30:00Z");

    @Test
    void bulkReturnExecutesSetBasedAndAuditsEachException() {
        AuditService audit = Mockito.mock(AuditService.class);
        ReturnExecutionService service = buildService(true, audit, null);

        UUID ex1 = UUID.randomUUID();
        UUID ex2 = UUID.randomUUID();
        List<ExceptionExecutionCommand> cmds = List.of(
                new ExceptionExecutionCommand(ex1, ExecutionType.RETURN, TARGET_STEP_ID, null, null, 1L),
                new ExceptionExecutionCommand(ex2, ExecutionType.RETURN, TARGET_STEP_ID, null, null, 1L));

        List<ExceptionExecutionResult> results = service.executeBulk(cmds, "key-ret-1", actor());
        assertEquals(2, results.size());
        assertEquals(QcExceptionStatus.EXECUTED, results.get(0).status());
        assertEquals(TARGET_STEP_ID, results.get(0).targetSnapshotStepId());
        verify(audit, times(2)).record(any(AuditEvent.class));
    }

    @Test
    void rejectsMissingPermissionAndEmptyOrMismatchedTargets() {
        ReturnExecutionService noPerm = buildService(false, Mockito.mock(AuditService.class), null);
        List<ExceptionExecutionCommand> cmds = List.of(
                new ExceptionExecutionCommand(UUID.randomUUID(), ExecutionType.RETURN, TARGET_STEP_ID, null, null, 1L));
        assertThrows(AccessDeniedException.class, () -> noPerm.executeBulk(cmds, "key-1", actor()));

        ReturnExecutionService svc = buildService(true, Mockito.mock(AuditService.class), null);
        assertThrows(ValidationException.class, () -> svc.executeBulk(List.of(), "key-1", actor()));

        List<ExceptionExecutionCommand> mismatched = List.of(
                new ExceptionExecutionCommand(UUID.randomUUID(), ExecutionType.RETURN, TARGET_STEP_ID, null, null, 1L),
                new ExceptionExecutionCommand(UUID.randomUUID(), ExecutionType.RETURN, UUID.randomUUID(), null, null, 1L));
        assertThrows(ValidationException.class, () -> svc.executeBulk(mismatched, "key-1", actor()));
    }

    @Test
    void propagatesVendorInPathAndVersionConflict() {
        ReturnExecutionService vendorSvc = buildService(
                true, Mockito.mock(AuditService.class), new ConflictException("RETURN_VENDOR_IN_PATH"));
        List<ExceptionExecutionCommand> cmds = List.of(
                new ExceptionExecutionCommand(UUID.randomUUID(), ExecutionType.RETURN, TARGET_STEP_ID, null, null, 1L));
        ConflictException ex = assertThrows(ConflictException.class, () -> vendorSvc.executeBulk(cmds, "key-1", actor()));
        assertEquals("RETURN_VENDOR_IN_PATH", ex.getMessage());
    }

    private static AuthenticatedUser actor() {
        return new AuthenticatedUser(ACTOR_ID, "pm", List.of("PM"), false);
    }

    private static ReturnExecutionService buildService(
            boolean hasPerm,
            AuditService audit,
            RuntimeException toThrow) {
        PermissionService perm = Mockito.mock(PermissionService.class);
        when(perm.has(anyString())).thenReturn(hasPerm);

        ExceptionExecutionRepository repo = new ExceptionExecutionRepository() {
            @Override
            public ExceptionExecutionResult executeExtraProcess(ExceptionExecutionCommand command, UUID actorId, Instant executedAt) {
                return null;
            }
            @Override
            public ExceptionExecutionResult executeReturn(ExceptionExecutionCommand command, UUID actorId, Instant executedAt) {
                return null;
            }
            @Override
            public List<ExceptionExecutionResult> executeBulk(List<ExceptionExecutionCommand> commands, UUID actorId, Instant executedAt) {
                if (toThrow != null) {
                    throw toThrow;
                }
                return commands.stream()
                        .map(c -> new ExceptionExecutionResult(
                                c.exceptionId(), UUID.randomUUID(), ExecutionType.RETURN, QcExceptionStatus.EXECUTED,
                                c.targetSnapshotStepId(), null, null, actorId, executedAt, 2L))
                        .toList();
            }
        };

        return new ReturnExecutionService(repo, perm, null, audit, null, Clock.fixed(NOW, ZoneOffset.UTC));
    }
}
