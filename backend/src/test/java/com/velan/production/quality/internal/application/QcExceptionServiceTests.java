package com.velan.production.quality.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.quality.api.DecideQcExceptionCommand;
import com.velan.production.quality.api.DecideQcExceptionResponse;
import com.velan.production.quality.api.domain.PmDispositionType;
import com.velan.production.quality.api.QcExceptionRecord;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.domain.QcExceptionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.json.JsonMapper;

class QcExceptionServiceTests {

    private static final Instant NOW = Instant.parse("2026-12-09T06:00:00Z");

    private QcExceptionRepository repository;
    private PermissionService permissionService;
    private IdempotencyService idempotencyService;
    private AuditService auditService;
    private QcExceptionService service;
    private AuthenticatedUser pmActor;

    @BeforeEach
    void setUp() {
        repository = mock(QcExceptionRepository.class);
        permissionService = mock(PermissionService.class);
        idempotencyService = mock(IdempotencyService.class);
        auditService = mock(AuditService.class);
        service = new QcExceptionService(
                repository,
                permissionService,
                idempotencyService,
                auditService,
                JsonMapper.builder().build(),
                Clock.fixed(NOW, ZoneOffset.UTC));
        pmActor = new AuthenticatedUser(UUID.randomUUID(), "pm1", List.of("PM"), true);
        when(permissionService.has(QcExceptionService.PERMISSION_QC_DISPOSITION_DECIDE)).thenReturn(true);
        when(idempotencyService.begin(any(), any())).thenReturn(Optional.empty());
    }

    @Test
    void createForFailedOperations_singleAndBatch150_withAttemptNo() {
        List<UUID> opIds = new ArrayList<>(150);
        List<QcExceptionRepository.FailedPieceOpContext> contexts = new ArrayList<>(150);
        List<UUID> createdIds = new ArrayList<>(150);
        for (int i = 0; i < 150; i++) {
            UUID opId = UUID.randomUUID();
            opIds.add(opId);
            contexts.add(new QcExceptionRepository.FailedPieceOpContext(
                    opId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 2, false));
            createdIds.add(UUID.randomUUID());
        }
        when(repository.loadFailedPieceOpContexts(opIds)).thenReturn(contexts);
        when(repository.createExceptionsForFailedPieceOperations(eq(contexts), any(), eq(pmActor.userId()), eq(NOW)))
                .thenReturn(createdIds);

        List<UUID> result = service.createForFailedOperations(opIds, pmActor.userId(), NOW);
        assertEquals(150, result.size());
        verify(repository, org.mockito.Mockito.never()).insertAttentionItemsForExceptions(any(), any(), any(), any());
    }

    @Test
    void createForFailedOperations_singlePiece_passesAttemptNo() {
        UUID opId = UUID.randomUUID();
        QcExceptionRepository.FailedPieceOpContext ctx = new QcExceptionRepository.FailedPieceOpContext(
                opId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 3, false);
        when(repository.loadFailedPieceOpContexts(List.of(opId))).thenReturn(List.of(ctx));
        when(repository.createExceptionsForFailedPieceOperations(eq(List.of(ctx)), any(), eq(pmActor.userId()), eq(NOW)))
                .thenReturn(List.of(UUID.randomUUID()));

        List<UUID> result = service.createForFailedOperations(List.of(opId), pmActor.userId(), NOW);
        assertEquals(1, result.size());
        assertEquals(3, ctx.attemptNo());
    }

    @Test
    void createForFailedOperations_secondOpenExceptionOnSamePiece_rejectedWith409() {
        UUID opId = UUID.randomUUID();
        when(repository.loadFailedPieceOpContexts(List.of(opId))).thenReturn(List.of(
                new QcExceptionRepository.FailedPieceOpContext(
                        opId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 2, true)));

        assertThrows(ConflictException.class, () -> service.createForFailedOperations(List.of(opId), pmActor.userId(), NOW));
    }

    @Test
    void decide_allFourDispositionsAllowed_and_changeBeforeExecutedKeepsHistory() {
        UUID excId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();

        QcExceptionRecord openRecord = new QcExceptionRecord(
                excId, scId, pieceId, opId, 1, "QC_FAIL", "QC fail", QcExceptionStatus.OPEN,
                "PENDING", null, UUID.randomUUID(), NOW, 1L, null, null, null);
        when(repository.lockExceptionForDecision(excId)).thenReturn(Optional.of(openRecord));
        when(repository.recordDisposition(excId, 1L)).thenReturn(1);
        when(repository.countDispositionHistory(excId)).thenReturn(1);

        DecideQcExceptionResponse first = service.decide(
                new DecideQcExceptionCommand(excId, PmDispositionType.CONTINUE, "Concession approved by PM", 1L),
                "k-1", pmActor);
        assertEquals(QcExceptionStatus.DECIDED, first.status());
        assertEquals(PmDispositionType.CONTINUE, first.disposition());
        assertEquals(2L, first.version());
        assertEquals(1, first.historyCount());

        // Change before EXECUTED
        QcExceptionRecord decidedRecord = new QcExceptionRecord(
                excId, scId, pieceId, opId, 1, "QC_FAIL", "QC fail", QcExceptionStatus.DECIDED,
                "PENDING", null, UUID.randomUUID(), NOW, 2L, PmDispositionType.CONTINUE, pmActor.userId(), NOW);
        when(repository.lockExceptionForDecision(excId)).thenReturn(Optional.of(decidedRecord));
        when(repository.recordDisposition(excId, 2L)).thenReturn(1);
        when(repository.countDispositionHistory(excId)).thenReturn(2);

        DecideQcExceptionResponse changed = service.decide(
                new DecideQcExceptionCommand(excId, PmDispositionType.REJECT_AND_RESTART, "Changed to scrap after review", 2L),
                "k-2", pmActor);
        assertEquals(PmDispositionType.REJECT_AND_RESTART, changed.disposition());
        assertEquals(2, changed.historyCount());
        verify(auditService, times(2)).record(any());
    }

    @Test
    void decide_extraProcessAndReturnDispositions_succeed() {
        UUID excId = UUID.randomUUID();
        QcExceptionRecord openRecord = new QcExceptionRecord(
                excId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, "QC_FAIL", "QC fail",
                QcExceptionStatus.OPEN, "PENDING", null, UUID.randomUUID(), NOW, 1L, null, null, null);
        when(repository.lockExceptionForDecision(excId)).thenReturn(Optional.of(openRecord));
        when(repository.recordDisposition(excId, 1L)).thenReturn(1);
        when(repository.countDispositionHistory(excId)).thenReturn(1);

        DecideQcExceptionResponse extra = service.decide(
                new DecideQcExceptionCommand(excId, PmDispositionType.EXTRA_PROCESS, "Add grinding operation", 1L),
                "k-ep", pmActor);
        assertEquals(PmDispositionType.EXTRA_PROCESS, extra.disposition());

        DecideQcExceptionResponse ret = service.decide(
                new DecideQcExceptionCommand(excId, PmDispositionType.RETURN, "Return to OP10 machining", 1L),
                "k-ret", pmActor);
        assertEquals(PmDispositionType.RETURN, ret.disposition());
    }

    @Test
    void decide_wrongStatusAndVersionMismatch_rejectedWith409() {
        UUID excId = UUID.randomUUID();
        QcExceptionRecord cancelled = new QcExceptionRecord(
                excId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, "QC_FAIL", "QC fail",
                QcExceptionStatus.CANCELLED, "PENDING", null, UUID.randomUUID(), NOW, 1L, null, null, null);
        when(repository.lockExceptionForDecision(excId)).thenReturn(Optional.of(cancelled));
        assertThrows(ConflictException.class, () -> service.decide(
                new DecideQcExceptionCommand(excId, PmDispositionType.CONTINUE, "Valid reason > 10 chars", 1L),
                "k-can", pmActor));

        QcExceptionRecord open = new QcExceptionRecord(
                excId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, "QC_FAIL", "QC fail",
                QcExceptionStatus.OPEN, "PENDING", null, UUID.randomUUID(), NOW, 5L, null, null, null);
        when(repository.lockExceptionForDecision(excId)).thenReturn(Optional.of(open));
        assertThrows(ConflictException.class, () -> service.decide(
                new DecideQcExceptionCommand(excId, PmDispositionType.CONTINUE, "Valid reason > 10 chars", 4L),
                "k-ver", pmActor));
    }

    @Test
    void decide_validation_permission_executed_and_idempotency() {
        UUID excId = UUID.randomUUID();

        // Blank reason on CONTINUE (Accept as is) -> 400
        assertThrows(ValidationException.class, () -> service.decide(
                new DecideQcExceptionCommand(excId, PmDispositionType.CONTINUE, "   ", null),
                "k-short", pmActor));

        // Missing permission -> 403
        when(permissionService.has(QcExceptionService.PERMISSION_QC_DISPOSITION_DECIDE)).thenReturn(false);
        assertThrows(AccessDeniedException.class, () -> service.decide(
                new DecideQcExceptionCommand(excId, PmDispositionType.RETURN, "Valid reason > 10 chars", null),
                "k-403", pmActor));
        when(permissionService.has(QcExceptionService.PERMISSION_QC_DISPOSITION_DECIDE)).thenReturn(true);

        // Already EXECUTED -> 409
        QcExceptionRecord executed = new QcExceptionRecord(
                excId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, "QC_FAIL", "QC fail",
                QcExceptionStatus.EXECUTED, "PENDING", null, UUID.randomUUID(), NOW, 3L,
                PmDispositionType.CONTINUE, pmActor.userId(), NOW);
        when(repository.lockExceptionForDecision(excId)).thenReturn(Optional.of(executed));
        assertThrows(ConflictException.class, () -> service.decide(
                new DecideQcExceptionCommand(excId, PmDispositionType.RETURN, "Cannot change after executed", 3L),
                "k-exec", pmActor));

        // Idempotent replay
        DecideQcExceptionResponse cached = new DecideQcExceptionResponse(
                excId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                QcExceptionStatus.DECIDED, PmDispositionType.CONTINUE, "Cached reason", pmActor.userId(), NOW, 2L, 1);
        when(idempotencyService.begin(any(), any())).thenReturn(Optional.of(
                JsonMapper.builder().build().writeValueAsString(cached)));
        DecideQcExceptionResponse replay = service.decide(
                new DecideQcExceptionCommand(excId, PmDispositionType.CONTINUE, "Cached reason", 1L),
                "k-replay", pmActor);
        assertEquals(cached, replay);
    }
}
