package com.velan.production.quality.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.application.ContinueExecutionService;
import com.velan.production.quality.internal.domain.ContinueExecutionPort;
import com.velan.production.quality.internal.domain.QcExecutionRepository;
import com.velan.production.quality.internal.domain.QcExecutionRepository.NextOperationCandidateRow;
import com.velan.production.quality.internal.domain.QcExecutionRepository.QcPieceStatusUpdate;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.json.JsonMapper;

class ContinueExecutionServiceTests {

    private static final Instant NOW = Instant.parse("2026-12-10T11:45:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final AuthenticatedUser PM = new AuthenticatedUser(
            UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"),
            "pm@velan.test",
            List.of("PM"),
            false);

    @SuppressWarnings("unchecked")
    private static JdbcContinueExecutionRepository repo(JdbcTemplate jdbc, QcExecutionRepository qcRepo) {
        ObjectProvider<JdbcTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(jdbc);
        return new JdbcContinueExecutionRepository(provider, qcRepo);
    }

    private static Object lockedRow(
            UUID excId, UUID scId, UUID pieceId, UUID opId,
            String excStatus, long ver, String pieceStatus, String opStatus,
            String scStatus, String disp, String reason) throws Exception {
        var ctor = Class.forName(JdbcContinueExecutionRepository.class.getName() + "$LockedContinueRow")
                .getDeclaredConstructor(UUID.class, UUID.class, UUID.class, UUID.class,
                        UUID.class, UUID.class,
                        String.class, long.class, String.class, String.class, String.class, String.class, String.class);
        ctor.setAccessible(true);
        return ctor.newInstance(excId, scId, pieceId, opId, UUID.randomUUID(), UUID.randomUUID(),
                excStatus, ver, pieceStatus, opStatus, scStatus, disp, reason);
    }

    @Test
    @SuppressWarnings("unchecked")
    void continueOneTransitionsOpToConcessionAcceptedNextOpReadyPieceInProductionExceptionResolvedAndWritesEventAndAudit()
            throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        QcExecutionRepository qcRepo = mock(QcExecutionRepository.class);
        UUID excId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID failedOpId = UUID.randomUUID();
        UUID nextOpId = UUID.randomUUID();

        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class))).thenReturn(List.of(
                lockedRow(excId, scId, pieceId, failedOpId, "DECIDED", 1L,
                        "ON_HOLD_QC_FAILED", "FAILED", "ACTIVE", "CONTINUE", "Minor cosmetic scratch accepted by PM")));
        when(qcRepo.findNextPendingOperationsForPieces(List.of(pieceId))).thenReturn(List.of(
                new NextOperationCandidateRow(pieceId, nextOpId, UUID.randomUUID(), 2, "IN_HOUSE")));
        when(jdbc.update(any(PreparedStatementCreator.class))).thenReturn(1, 1, 1);

        AuditService audit = mock(AuditService.class);
        PermissionService perms = mock(PermissionService.class);
        when(perms.has(ContinueExecutionService.PERMISSION_QC_DISPOSITION_DECIDE)).thenReturn(true);

        ContinueExecutionService service = new ContinueExecutionService(
                repo(jdbc, qcRepo), perms, null, audit, JsonMapper.builder().build(), FIXED_CLOCK);

        ExceptionExecutionResult res = service.execute(
                new ExceptionExecutionCommand(excId, ExecutionType.CONTINUE, null, null, null, 1L),
                "cont-1", PM);

        assertEquals(QcExceptionStatus.RESOLVED, res.status());
        assertEquals(ExecutionType.CONTINUE, res.executionType());
        verify(qcRepo).markPieceOperationsReady(List.of(nextOpId));
        verify(qcRepo).updatePiecesStatus(List.of(new QcPieceStatusUpdate(pieceId, "IN_PRODUCTION")), NOW);
        verify(audit, times(1)).record(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void continueOnLastStepLeavesPieceInProductionForCompletionEngine() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        QcExecutionRepository qcRepo = mock(QcExecutionRepository.class);
        UUID excId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID failedOpId = UUID.randomUUID();

        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class))).thenReturn(List.of(
                lockedRow(excId, scId, pieceId, failedOpId, "DECIDED", 1L,
                        "ON_HOLD_QC_FAILED", "FAILED", "ACTIVE", "CONTINUE", "Final step concession approved")));
        when(qcRepo.findNextPendingOperationsForPieces(List.of(pieceId))).thenReturn(List.of());
        when(qcRepo.findPiecesWithUnresolvedOperations(List.of(pieceId), List.of(failedOpId))).thenReturn(List.of());
        when(jdbc.update(any(PreparedStatementCreator.class))).thenReturn(1, 1, 1);

        List<ExceptionExecutionResult> res = repo(jdbc, qcRepo).executeContinueBulk(
                List.of(new ExceptionExecutionCommand(excId, ExecutionType.CONTINUE, null, null, null, 1L)),
                PM.userId(), NOW);

        assertEquals(1, res.size());
        verify(qcRepo, never()).markPieceOperationsReady(anyList());
        verify(qcRepo).updatePiecesStatus(List.of(new QcPieceStatusUpdate(pieceId, "IN_PRODUCTION")), NOW);
    }

    @Test
    @SuppressWarnings("unchecked")
    void continueWithVendorNextStepLeavesVendorOpPending() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        QcExecutionRepository qcRepo = mock(QcExecutionRepository.class);
        UUID excId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID failedOpId = UUID.randomUUID();
        UUID vendorOpId = UUID.randomUUID();

        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class))).thenReturn(List.of(
                lockedRow(excId, scId, pieceId, failedOpId, "DECIDED", 1L,
                        "ON_HOLD_QC_FAILED", "FAILED", "ACTIVE", "CONTINUE", "Accepted prior to vendor step")));
        when(qcRepo.findNextPendingOperationsForPieces(List.of(pieceId))).thenReturn(List.of(
                new NextOperationCandidateRow(pieceId, vendorOpId, UUID.randomUUID(), 2, "VENDOR")));
        when(jdbc.update(any(PreparedStatementCreator.class))).thenReturn(1, 1, 1);

        repo(jdbc, qcRepo).executeContinueBulk(
                List.of(new ExceptionExecutionCommand(excId, ExecutionType.CONTINUE, null, null, null, 1L)),
                PM.userId(), NOW);

        verify(qcRepo, never()).markPieceOperationsReady(anyList());
        verify(qcRepo).updatePiecesStatus(List.of(new QcPieceStatusUpdate(pieceId, "IN_PRODUCTION")), NOW);
    }

    @Test
    @SuppressWarnings("unchecked")
    void continue150ExceptionsUsesSameConstantSqlCountAsOne() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        QcExecutionRepository qcRepo = mock(QcExecutionRepository.class);
        UUID scId = UUID.randomUUID();
        List<ExceptionExecutionCommand> cmds = new java.util.ArrayList<>(150);
        List<Object> rows = new java.util.ArrayList<>(150);
        List<NextOperationCandidateRow> nexts = new java.util.ArrayList<>(150);

        for (int i = 0; i < 150; i++) {
            UUID excId = UUID.randomUUID();
            UUID pieceId = UUID.randomUUID();
            UUID opId = UUID.randomUUID();
            cmds.add(new ExceptionExecutionCommand(excId, ExecutionType.CONTINUE, null, null, null, 1L));
            rows.add(lockedRow(excId, scId, pieceId, opId, "DECIDED", 1L,
                    "ON_HOLD_QC_FAILED", "FAILED", "ACTIVE", "CONTINUE", "Concession approved by PM"));
            nexts.add(new NextOperationCandidateRow(pieceId, UUID.randomUUID(), UUID.randomUUID(), 2, "IN_HOUSE"));
        }

        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class))).thenReturn(rows);
        when(qcRepo.findNextPendingOperationsForPieces(anyList())).thenReturn(nexts);
        when(jdbc.update(any(PreparedStatementCreator.class))).thenReturn(150, 150, 150);

        List<ExceptionExecutionResult> res = repo(jdbc, qcRepo).executeContinueBulk(cmds, PM.userId(), NOW);

        assertEquals(150, res.size());
        verify(jdbc, times(1)).query(any(PreparedStatementCreator.class), any(RowMapper.class));
        verify(jdbc, times(3)).update(any(PreparedStatementCreator.class));
        verify(qcRepo, times(1)).findNextPendingOperationsForPieces(anyList());
        verify(qcRepo, times(1)).markPieceOperationsReady(anyList());
        verify(qcRepo, times(1)).updatePiecesStatus(anyList(), eq(NOW));
    }

    @Test
    @SuppressWarnings("unchecked")
    void wrongDispositionThrows422AndWritesNothing() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        QcExecutionRepository qcRepo = mock(QcExecutionRepository.class);
        UUID excId = UUID.randomUUID();
        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class))).thenReturn(List.of(
                lockedRow(excId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                        "DECIDED", 1L, "ON_HOLD_QC_FAILED", "FAILED", "ACTIVE", "RETURN_TO_EARLIER_OPERATION", "Valid reason > 10")));

        assertThrows(BusinessRuleException.class, () -> repo(jdbc, qcRepo).executeContinueBulk(
                List.of(new ExceptionExecutionCommand(excId, ExecutionType.CONTINUE, null, null, null, 1L)),
                PM.userId(), NOW));
        verify(jdbc, never()).update(any(PreparedStatementCreator.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void notDecidedThrows409AndWritesNothing() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        QcExecutionRepository qcRepo = mock(QcExecutionRepository.class);
        UUID excId = UUID.randomUUID();
        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class))).thenReturn(List.of(
                lockedRow(excId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                        "OPEN", 1L, "ON_HOLD_QC_FAILED", "FAILED", "ACTIVE", "CONTINUE", "Valid reason > 10")));

        assertThrows(ConflictException.class, () -> repo(jdbc, qcRepo).executeContinueBulk(
                List.of(new ExceptionExecutionCommand(excId, ExecutionType.CONTINUE, null, null, null, 1L)),
                PM.userId(), NOW));
        verify(jdbc, never()).update(any(PreparedStatementCreator.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void scNotActiveThrows422AndWritesNothing() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        QcExecutionRepository qcRepo = mock(QcExecutionRepository.class);
        UUID excId = UUID.randomUUID();
        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class))).thenReturn(List.of(
                lockedRow(excId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                        "DECIDED", 1L, "ON_HOLD_QC_FAILED", "FAILED", "CANCELLED", "CONTINUE", "Valid reason > 10")));

        assertThrows(BusinessRuleException.class, () -> repo(jdbc, qcRepo).executeContinueBulk(
                List.of(new ExceptionExecutionCommand(excId, ExecutionType.CONTINUE, null, null, null, 1L)),
                PM.userId(), NOW));
        verify(jdbc, never()).update(any(PreparedStatementCreator.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void shortReasonInDispositionThrows422AndWritesNothing() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        QcExecutionRepository qcRepo = mock(QcExecutionRepository.class);
        UUID excId = UUID.randomUUID();
        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class))).thenReturn(List.of(
                lockedRow(excId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                        "DECIDED", 1L, "ON_HOLD_QC_FAILED", "FAILED", "ACTIVE", "CONTINUE", "short")));

        assertThrows(BusinessRuleException.class, () -> repo(jdbc, qcRepo).executeContinueBulk(
                List.of(new ExceptionExecutionCommand(excId, ExecutionType.CONTINUE, null, null, null, 1L)),
                PM.userId(), NOW));
        verify(jdbc, never()).update(any(PreparedStatementCreator.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void mixedValidAndInvalidThrowsAllOrNothingAndWritesNothing() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        QcExecutionRepository qcRepo = mock(QcExecutionRepository.class);
        UUID validId = UUID.randomUUID();
        UUID badId = UUID.randomUUID();
        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class))).thenReturn(List.of(
                lockedRow(validId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                        "DECIDED", 1L, "ON_HOLD_QC_FAILED", "FAILED", "ACTIVE", "CONTINUE", "Valid reason > 10"),
                lockedRow(badId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                        "EXECUTED", 2L, "IN_PRODUCTION", "PASSED", "ACTIVE", "CONTINUE", "Valid reason > 10")));

        assertThrows(ConflictException.class, () -> repo(jdbc, qcRepo).executeContinueBulk(
                List.of(
                        new ExceptionExecutionCommand(validId, ExecutionType.CONTINUE, null, null, null, 1L),
                        new ExceptionExecutionCommand(badId, ExecutionType.CONTINUE, null, null, null, 2L)),
                PM.userId(), NOW));
        verify(jdbc, never()).update(any(PreparedStatementCreator.class));
    }

    @Test
    void siblingsUntouchedAndNoEcrEventOrOutboxCreated() throws Exception {
        String repoSrc = Files.readString(Path.of(
                "src/main/java/com/velan/production/quality/internal/infrastructure/JdbcContinueExecutionRepository.java"));
        String svcSrc = Files.readString(Path.of(
                "src/main/java/com/velan/production/quality/internal/application/ContinueExecutionService.java"));
        assertTrue(!repoSrc.contains("outbox_events"));
        assertTrue(!svcSrc.contains("ApplicationEventPublisher"));
        assertTrue(repoSrc.contains("WHERE qe.id = ANY(?)"));
        assertTrue(repoSrc.contains("WHERE id = ANY(?)"));
    }

    @Test
    void continueCallsDailyPriorityCompletionPortOncePerDistinctProductStepPair() {
        ContinueExecutionPort port = mock(ContinueExecutionPort.class);
        PermissionService perms = mock(PermissionService.class);
        when(perms.has("QC_DISPOSITION_DECIDE")).thenReturn(true);
        AuditService audit = mock(AuditService.class);
        DailyPriorityEntryCompletionPort dpPort = mock(DailyPriorityEntryCompletionPort.class);

        UUID exc1 = UUID.randomUUID();
        UUID exc2 = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID snapshotStepId = UUID.randomUUID();

        when(port.executeContinueBulkWithContext(anyList(), eq(PM.userId()), eq(NOW))).thenReturn(List.of(
                new ContinueExecutionPort.ContinueOutcome(
                        new ExceptionExecutionResult(exc1, UUID.randomUUID(), ExecutionType.CONTINUE,
                                QcExceptionStatus.RESOLVED, null, null, null, null, PM.userId(), NOW, 2L),
                        scProductId, snapshotStepId),
                new ContinueExecutionPort.ContinueOutcome(
                        new ExceptionExecutionResult(exc2, UUID.randomUUID(), ExecutionType.CONTINUE,
                                QcExceptionStatus.RESOLVED, null, null, null, null, PM.userId(), NOW, 2L),
                        scProductId, snapshotStepId)));

        ContinueExecutionService service = new ContinueExecutionService(
                port, perms, null, audit, dpPort, JsonMapper.builder().build(), FIXED_CLOCK);

        service.executeBulk(
                List.of(
                        new ExceptionExecutionCommand(exc1, ExecutionType.CONTINUE, null, null, null, 1L),
                        new ExceptionExecutionCommand(exc2, ExecutionType.CONTINUE, null, null, null, 1L)),
                "k-dp-done",
                PM);

        verify(dpPort, times(1)).markDoneIfCompleted(scProductId, snapshotStepId, PM.userId(), NOW);
    }
}
