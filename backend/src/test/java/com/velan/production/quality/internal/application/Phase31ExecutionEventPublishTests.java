package com.velan.production.quality.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.ExtraProcessExecutedEvent;
import com.velan.production.quality.api.QcExceptionRecord;
import com.velan.production.quality.api.ReturnExecutedEvent;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.PmDispositionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository;
import com.velan.production.quality.internal.domain.QcExceptionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

class Phase31ExecutionEventPublishTests {

    private static final Instant NOW = Instant.parse("2026-12-10T09:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final AuthenticatedUser ACTOR = new AuthenticatedUser(
            UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"),
            "pm@velan.test",
            List.of("PM"),
            false);

    @AfterEach
    void cleanSync() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void extraProcessSinglePublishesOnceAfterCommitWithExactExceptionId() {
        QcExceptionRepository excRepo = mock(QcExceptionRepository.class);
        ExceptionExecutionRepository execRepo = mock(ExceptionExecutionRepository.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        ExtraProcessExecutionService service = new ExtraProcessExecutionService(
                excRepo, execRepo, null, null, null, mock(AuditService.class),
                publisher, JsonMapper.builder().build(), FIXED_CLOCK);

        UUID excId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        when(excRepo.lockExceptionForDecision(excId)).thenReturn(Optional.of(new QcExceptionRecord(
                excId, scId, pieceId, UUID.randomUUID(), 1, "QC_FAIL", "reason",
                QcExceptionStatus.DECIDED, "PENDING", null, ACTOR.userId(), NOW, 1L,
                PmDispositionType.EXTRA_PROCESS, ACTOR.userId(), NOW)));
        when(execRepo.executeExtraProcess(any(), any(), any())).thenReturn(new ExceptionExecutionResult(
                excId, pieceId, ExecutionType.EXTRA_PROCESS, QcExceptionStatus.EXECUTED,
                null, UUID.randomUUID(), UUID.randomUUID(), ACTOR.userId(), NOW, 2L));

        ExceptionExecutionCommand cmd = new ExceptionExecutionCommand(
                excId, ExecutionType.EXTRA_PROCESS, null, opId, null, 1L);

        TransactionSynchronizationManager.initSynchronization();
        service.execute(cmd, "ep-single", ACTOR);
        verify(publisher, never()).publishEvent(any());
        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
        }

        ArgumentCaptor<ExtraProcessExecutedEvent> captor = ArgumentCaptor.forClass(ExtraProcessExecutedEvent.class);
        verify(publisher, times(1)).publishEvent(captor.capture());
        assertEquals(List.of(excId), captor.getValue().exceptionIds());
        assertEquals(scId, captor.getValue().scId());
        assertEquals(ACTOR.userId(), captor.getValue().executedBy());
        assertEquals(NOW, captor.getValue().executedAt());
    }

    @Test
    void extraProcessBulkPublishesOnceAfterCommitWithAllExceptionIds() {
        QcExceptionRepository excRepo = mock(QcExceptionRepository.class);
        ExceptionExecutionRepository execRepo = mock(ExceptionExecutionRepository.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        ExtraProcessExecutionService service = new ExtraProcessExecutionService(
                excRepo, execRepo, null, null, null, mock(AuditService.class),
                publisher, JsonMapper.builder().build(), FIXED_CLOCK);

        UUID exc1 = UUID.randomUUID();
        UUID exc2 = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        when(execRepo.executeExtraProcessBulk(anyList(), any(), any())).thenReturn(List.of(
                new ExceptionExecutionResult(exc1, UUID.randomUUID(), ExecutionType.EXTRA_PROCESS,
                        QcExceptionStatus.EXECUTED, null, UUID.randomUUID(), UUID.randomUUID(), ACTOR.userId(), NOW, 2L),
                new ExceptionExecutionResult(exc2, UUID.randomUUID(), ExecutionType.EXTRA_PROCESS,
                        QcExceptionStatus.EXECUTED, null, UUID.randomUUID(), UUID.randomUUID(), ACTOR.userId(), NOW, 2L)));

        List<ExceptionExecutionCommand> cmds = List.of(
                new ExceptionExecutionCommand(exc1, ExecutionType.EXTRA_PROCESS, null, opId, null, 1L),
                new ExceptionExecutionCommand(exc2, ExecutionType.EXTRA_PROCESS, null, opId, null, 1L));

        TransactionSynchronizationManager.initSynchronization();
        service.executeBulk(cmds, "ep-bulk", ACTOR);
        verify(publisher, never()).publishEvent(any());
        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
        }

        ArgumentCaptor<ExtraProcessExecutedEvent> captor = ArgumentCaptor.forClass(ExtraProcessExecutedEvent.class);
        verify(publisher, times(1)).publishEvent(captor.capture());
        assertEquals(List.of(exc1, exc2), captor.getValue().exceptionIds());
        assertNull(captor.getValue().scId());
    }

    @Test
    void extraProcessRollbackPublishesNothing() {
        QcExceptionRepository excRepo = mock(QcExceptionRepository.class);
        ExceptionExecutionRepository execRepo = mock(ExceptionExecutionRepository.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        ExtraProcessExecutionService service = new ExtraProcessExecutionService(
                excRepo, execRepo, null, null, null, mock(AuditService.class),
                publisher, JsonMapper.builder().build(), FIXED_CLOCK);

        UUID excId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        when(excRepo.lockExceptionForDecision(excId)).thenReturn(Optional.of(new QcExceptionRecord(
                excId, UUID.randomUUID(), pieceId, UUID.randomUUID(), 1, "QC_FAIL", "reason",
                QcExceptionStatus.DECIDED, "PENDING", null, ACTOR.userId(), NOW, 1L,
                PmDispositionType.EXTRA_PROCESS, ACTOR.userId(), NOW)));
        when(execRepo.executeExtraProcess(any(), any(), any())).thenReturn(new ExceptionExecutionResult(
                excId, pieceId, ExecutionType.EXTRA_PROCESS, QcExceptionStatus.EXECUTED,
                null, UUID.randomUUID(), UUID.randomUUID(), ACTOR.userId(), NOW, 2L));

        ExceptionExecutionCommand cmd = new ExceptionExecutionCommand(
                excId, ExecutionType.EXTRA_PROCESS, null, opId, null, 1L);

        TransactionSynchronizationManager.initSynchronization();
        service.execute(cmd, "ep-rollback", ACTOR);
        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        }
        verify(publisher, never()).publishEvent(any());
    }

    @Test
    void returnSinglePublishesOnceAfterCommitWithExactExceptionId() {
        ExceptionExecutionRepository execRepo = mock(ExceptionExecutionRepository.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        ReturnExecutionService service = new ReturnExecutionService(
                execRepo, null, null, mock(AuditService.class),
                publisher, JsonMapper.builder().build(), FIXED_CLOCK);

        UUID excId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        when(execRepo.executeBulk(anyList(), any(), any())).thenReturn(List.of(
                new ExceptionExecutionResult(excId, UUID.randomUUID(), ExecutionType.RETURN,
                        QcExceptionStatus.EXECUTED, stepId, null, UUID.randomUUID(), ACTOR.userId(), NOW, 2L)));

        List<ExceptionExecutionCommand> cmds = List.of(
                new ExceptionExecutionCommand(excId, ExecutionType.RETURN, stepId, null, null, 1L));

        TransactionSynchronizationManager.initSynchronization();
        service.executeBulk(cmds, "ret-single", ACTOR);
        verify(publisher, never()).publishEvent(any());
        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
        }

        ArgumentCaptor<ReturnExecutedEvent> captor = ArgumentCaptor.forClass(ReturnExecutedEvent.class);
        verify(publisher, times(1)).publishEvent(captor.capture());
        assertEquals(List.of(excId), captor.getValue().exceptionIds());
        assertEquals(ACTOR.userId(), captor.getValue().executedBy());
        assertEquals(NOW, captor.getValue().executedAt());
    }

    @Test
    void returnBulkPublishesOnceAfterCommitWithAllExceptionIds() {
        ExceptionExecutionRepository execRepo = mock(ExceptionExecutionRepository.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        ReturnExecutionService service = new ReturnExecutionService(
                execRepo, null, null, mock(AuditService.class),
                publisher, JsonMapper.builder().build(), FIXED_CLOCK);

        UUID exc1 = UUID.randomUUID();
        UUID exc2 = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        when(execRepo.executeBulk(anyList(), any(), any())).thenReturn(List.of(
                new ExceptionExecutionResult(exc1, UUID.randomUUID(), ExecutionType.RETURN,
                        QcExceptionStatus.EXECUTED, stepId, null, UUID.randomUUID(), ACTOR.userId(), NOW, 2L),
                new ExceptionExecutionResult(exc2, UUID.randomUUID(), ExecutionType.RETURN,
                        QcExceptionStatus.EXECUTED, stepId, null, UUID.randomUUID(), ACTOR.userId(), NOW, 2L)));

        List<ExceptionExecutionCommand> cmds = List.of(
                new ExceptionExecutionCommand(exc1, ExecutionType.RETURN, stepId, null, null, 1L),
                new ExceptionExecutionCommand(exc2, ExecutionType.RETURN, stepId, null, null, 1L));

        TransactionSynchronizationManager.initSynchronization();
        service.executeBulk(cmds, "ret-bulk", ACTOR);
        verify(publisher, never()).publishEvent(any());
        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
        }

        ArgumentCaptor<ReturnExecutedEvent> captor = ArgumentCaptor.forClass(ReturnExecutedEvent.class);
        verify(publisher, times(1)).publishEvent(captor.capture());
        assertEquals(List.of(exc1, exc2), captor.getValue().exceptionIds());
        assertEquals(ACTOR.userId(), captor.getValue().executedBy());
        assertEquals(NOW, captor.getValue().executedAt());
    }

    @Test
    void returnRollbackPublishesNothing() {
        ExceptionExecutionRepository execRepo = mock(ExceptionExecutionRepository.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        ReturnExecutionService service = new ReturnExecutionService(
                execRepo, null, null, mock(AuditService.class),
                publisher, JsonMapper.builder().build(), FIXED_CLOCK);

        UUID exc1 = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        when(execRepo.executeBulk(anyList(), any(), any())).thenReturn(List.of(
                new ExceptionExecutionResult(exc1, UUID.randomUUID(), ExecutionType.RETURN,
                        QcExceptionStatus.EXECUTED, stepId, null, UUID.randomUUID(), ACTOR.userId(), NOW, 2L)));

        List<ExceptionExecutionCommand> cmds = List.of(
                new ExceptionExecutionCommand(exc1, ExecutionType.RETURN, stepId, null, null, 1L));

        TransactionSynchronizationManager.initSynchronization();
        service.executeBulk(cmds, "ret-rollback", ACTOR);
        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        }
        verify(publisher, never()).publishEvent(any());
    }
}
