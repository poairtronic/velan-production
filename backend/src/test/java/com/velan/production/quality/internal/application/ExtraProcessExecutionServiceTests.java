package com.velan.production.quality.internal.application;

import com.velan.production.quality.api.DynamicLimitInput;
import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.QcExceptionRecord;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.PmDispositionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository;
import com.velan.production.quality.internal.domain.QcExceptionRepository;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.security.access.AccessDeniedException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExtraProcessExecutionServiceTests {

    private static final UUID ACTOR_ID = UUID.randomUUID();
    private static final UUID EX_ID = UUID.randomUUID();
    private static final UUID PIECE_ID = UUID.randomUUID();
    private static final UUID OP_ID = UUID.randomUUID();
    private static final UUID DYN_PARAM_ID = UUID.randomUUID();
    private static final UUID STAT_PARAM_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-09T07:00:00Z");

    @Test
    void happyPathExecutesExtraProcessAndAudits() {
        AuditService audit = Mockito.mock(AuditService.class);
        ExtraProcessExecutionService service = buildService(
                decidedExtraException(),
                new ExtraProcessExecutionService.MasterOperationInfo(OP_ID, "IN_HOUSE", true),
                List.of(
                        new ExtraProcessExecutionService.MasterParameterInfo(DYN_PARAM_ID, "DYNAMIC", "NUMERIC"),
                        new ExtraProcessExecutionService.MasterParameterInfo(STAT_PARAM_ID, "STATIC", "TEXT")),
                true,
                audit);

        ExceptionExecutionCommand cmd = new ExceptionExecutionCommand(
                EX_ID,
                ExecutionType.EXTRA_PROCESS,
                null,
                OP_ID,
                "Skim grind bore",
                1L,
                List.of(new DynamicLimitInput(DYN_PARAM_ID, new BigDecimal("10.0"), new BigDecimal("10.5"), new BigDecimal("10.2"))));

        ExceptionExecutionResult res = service.execute(cmd, "key-1", actor());
        assertEquals(QcExceptionStatus.EXECUTED, res.status());
        assertEquals(2L, res.version());
        verify(audit).record(any(AuditEvent.class));
    }

    @Test
    void rejectsMissingPermission() {
        ExtraProcessExecutionService service = buildService(
                decidedExtraException(),
                new ExtraProcessExecutionService.MasterOperationInfo(OP_ID, "IN_HOUSE", true),
                List.of(),
                false,
                Mockito.mock(AuditService.class));

        ExceptionExecutionCommand cmd = new ExceptionExecutionCommand(
                EX_ID, ExecutionType.EXTRA_PROCESS, null, OP_ID, null, 1L);

        assertThrows(AccessDeniedException.class, () -> service.execute(cmd, "key-1", actor()));
    }

    @Test
    void rejectsWrongDispositionAndWrongStatusAndVersionConflict() {
        QcExceptionRecord openEx = new QcExceptionRecord(
                EX_ID, UUID.randomUUID(), PIECE_ID, UUID.randomUUID(), 1, "QC_FAIL", "reason",
                QcExceptionStatus.OPEN, "PENDING", null, ACTOR_ID, NOW, 1L, PmDispositionType.EXTRA_PROCESS, null, null);
        ExtraProcessExecutionService serviceOpen = buildService(openEx, null, List.of(), true, Mockito.mock(AuditService.class));
        ExceptionExecutionCommand cmd = new ExceptionExecutionCommand(
                EX_ID, ExecutionType.EXTRA_PROCESS, null, OP_ID, null, 1L);
        assertThrows(ConflictException.class, () -> serviceOpen.execute(cmd, "key-1", actor()));

        QcExceptionRecord returnEx = new QcExceptionRecord(
                EX_ID, UUID.randomUUID(), PIECE_ID, UUID.randomUUID(), 1, "QC_FAIL", "reason",
                QcExceptionStatus.DECIDED, "PENDING", null, ACTOR_ID, NOW, 1L, PmDispositionType.RETURN, ACTOR_ID, NOW);
        ExtraProcessExecutionService serviceReturn = buildService(returnEx, null, List.of(), true, Mockito.mock(AuditService.class));
        assertThrows(ConflictException.class, () -> serviceReturn.execute(cmd, "key-1", actor()));

        ExtraProcessExecutionService serviceVersion = buildService(decidedExtraException(), null, List.of(), true, Mockito.mock(AuditService.class));
        ExceptionExecutionCommand badVer = new ExceptionExecutionCommand(
                EX_ID, ExecutionType.EXTRA_PROCESS, null, OP_ID, null, 99L);
        assertThrows(ConflictException.class, () -> serviceVersion.execute(badVer, "key-1", actor()));
    }

    @Test
    void rejectsInactiveWrongKindNoParamsAndInvalidDynamicLimits() {
        ExtraProcessExecutionService inactiveOp = buildService(
                decidedExtraException(),
                new ExtraProcessExecutionService.MasterOperationInfo(OP_ID, "IN_HOUSE", false),
                List.of(new ExtraProcessExecutionService.MasterParameterInfo(STAT_PARAM_ID, "STATIC", "TEXT")),
                true,
                Mockito.mock(AuditService.class));
        ExceptionExecutionCommand cmd = new ExceptionExecutionCommand(
                EX_ID, ExecutionType.EXTRA_PROCESS, null, OP_ID, null, 1L);
        assertThrows(ValidationException.class, () -> inactiveOp.execute(cmd, "key-1", actor()));

        ExtraProcessExecutionService vendorOp = buildService(
                decidedExtraException(),
                new ExtraProcessExecutionService.MasterOperationInfo(OP_ID, "VENDOR", true),
                List.of(new ExtraProcessExecutionService.MasterParameterInfo(STAT_PARAM_ID, "STATIC", "TEXT")),
                true,
                Mockito.mock(AuditService.class));
        assertThrows(ValidationException.class, () -> vendorOp.execute(cmd, "key-1", actor()));

        ExtraProcessExecutionService noParams = buildService(
                decidedExtraException(),
                new ExtraProcessExecutionService.MasterOperationInfo(OP_ID, "IN_HOUSE", true),
                List.of(),
                true,
                Mockito.mock(AuditService.class));
        assertThrows(ValidationException.class, () -> noParams.execute(cmd, "key-1", actor()));

        ExtraProcessExecutionService missingDynLimit = buildService(
                decidedExtraException(),
                new ExtraProcessExecutionService.MasterOperationInfo(OP_ID, "IN_HOUSE", true),
                List.of(new ExtraProcessExecutionService.MasterParameterInfo(DYN_PARAM_ID, "DYNAMIC", "NUMERIC")),
                true,
                Mockito.mock(AuditService.class));
        assertThrows(ValidationException.class, () -> missingDynLimit.execute(cmd, "key-1", actor()));

        ExceptionExecutionCommand limitOnStatic = new ExceptionExecutionCommand(
                EX_ID, ExecutionType.EXTRA_PROCESS, null, OP_ID, null, 1L,
                List.of(new DynamicLimitInput(STAT_PARAM_ID, BigDecimal.ONE, BigDecimal.TEN, null)));
        ExtraProcessExecutionService staticLimitSvc = buildService(
                decidedExtraException(),
                new ExtraProcessExecutionService.MasterOperationInfo(OP_ID, "IN_HOUSE", true),
                List.of(new ExtraProcessExecutionService.MasterParameterInfo(STAT_PARAM_ID, "STATIC", "TEXT")),
                true,
                Mockito.mock(AuditService.class));
        assertThrows(ValidationException.class, () -> staticLimitSvc.execute(limitOnStatic, "key-1", actor()));

        // Q29-17: missing targetValue (even with min+max) -> 422 BusinessRuleException naming parameter; target-only succeeds
        ExceptionExecutionCommand missingTarget = new ExceptionExecutionCommand(
                EX_ID, ExecutionType.EXTRA_PROCESS, null, OP_ID, null, 1L,
                List.of(new DynamicLimitInput(DYN_PARAM_ID, BigDecimal.ONE, BigDecimal.TEN, null)));
        assertThrows(BusinessRuleException.class, () -> missingDynLimit.execute(missingTarget, "key-no-tgt", actor()));

        ExceptionExecutionCommand targetOnly = new ExceptionExecutionCommand(
                EX_ID, ExecutionType.EXTRA_PROCESS, null, OP_ID, null, 1L,
                List.of(new DynamicLimitInput(DYN_PARAM_ID, null, null, new BigDecimal("5.5"))));
        assertEquals(QcExceptionStatus.EXECUTED, missingDynLimit.execute(targetOnly, "key-tgt-only", actor()).status());
    }

    private static AuthenticatedUser actor() {
        return new AuthenticatedUser(ACTOR_ID, "pm", List.of("PM"), false);
    }

    private static QcExceptionRecord decidedExtraException() {
        return new QcExceptionRecord(
                EX_ID, UUID.randomUUID(), PIECE_ID, UUID.randomUUID(), 1, "QC_FAIL", "reason",
                QcExceptionStatus.DECIDED, "PENDING", null, ACTOR_ID, NOW, 1L,
                PmDispositionType.EXTRA_PROCESS, ACTOR_ID, NOW);
    }

    private static ExtraProcessExecutionService buildService(
            QcExceptionRecord record,
            ExtraProcessExecutionService.MasterOperationInfo opInfo,
            List<ExtraProcessExecutionService.MasterParameterInfo> params,
            boolean hasPerm,
            AuditService audit) {
        QcExceptionRepository exRepo = Mockito.mock(QcExceptionRepository.class);
        when(exRepo.lockExceptionForDecision(EX_ID)).thenReturn(Optional.ofNullable(record));

        ExceptionExecutionRepository execRepo = new ExceptionExecutionRepository() {
            @Override
            public ExceptionExecutionResult executeExtraProcess(ExceptionExecutionCommand command, UUID actorId, Instant executedAt) {
                return new ExceptionExecutionResult(
                        command.exceptionId(), PIECE_ID, ExecutionType.EXTRA_PROCESS, QcExceptionStatus.EXECUTED,
                        null, UUID.randomUUID(), UUID.randomUUID(), actorId, executedAt, 2L);
            }
            @Override
            public ExceptionExecutionResult executeReturn(ExceptionExecutionCommand command, UUID actorId, Instant executedAt) { return null; }
            @Override
            public List<ExceptionExecutionResult> executeBulk(List<ExceptionExecutionCommand> commands, UUID actorId, Instant executedAt) { return List.of(); }
        };

        ExtraProcessExecutionService.MasterOperationLookup opLookup = new ExtraProcessExecutionService.MasterOperationLookup() {
            @Override
            public Optional<ExtraProcessExecutionService.MasterOperationInfo> findOperation(UUID operationId) {
                return Optional.ofNullable(opInfo);
            }
            @Override
            public List<ExtraProcessExecutionService.MasterParameterInfo> findOperationParameters(UUID operationId) {
                return params;
            }
        };

        PermissionService perm = Mockito.mock(PermissionService.class);
        when(perm.has(anyString())).thenReturn(hasPerm);
        return new ExtraProcessExecutionService(
                exRepo, execRepo, opLookup, perm, null, audit, null, Clock.fixed(NOW, ZoneOffset.UTC));
    }
}
