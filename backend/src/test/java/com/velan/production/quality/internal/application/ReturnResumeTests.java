package com.velan.production.quality.internal.application;

import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.quality.api.SubmitQcPieceOperationsRequest;
import com.velan.production.quality.api.SubmitQcPieceOperationsRequest.SubmitRowRef;
import com.velan.production.quality.api.SubmitQcPieceOperationsResponse;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository;
import com.velan.production.quality.internal.domain.QcExecutionRepository;
import com.velan.production.quality.internal.domain.QcValueStatus;
import com.velan.production.quality.internal.infrastructure.JdbcExceptionExecutionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.SectionScope;
import com.velan.production.shared.security.SectionScopeResolver;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReturnResumeTests {

    private static final UUID ACTOR_ID = UUID.randomUUID();
    private static final UUID SC_ID = UUID.randomUUID();
    private static final UUID SC_PRODUCT_ID = UUID.randomUUID();
    private static final UUID SNAPSHOT_STEP_ID = UUID.randomUUID();
    private static final UUID OPERATION_ID = UUID.randomUUID();
    private static final UUID SECTION_ID = UUID.randomUUID();
    private static final UUID PARAM_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-09T11:00:00Z");

    @Test
    void passOfFailedStepWithNextInHouseStepResumesToInProductionAndReadiesNext() {
        UUID opId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID nextOpId = UUID.randomUUID();

        QcExecutionRepository repo = mockBaseRepo(List.of(opRow(opId, pieceId, "IN_PRODUCTION_REWORK")), List.of());
        when(repo.findNextPendingOperationsForPieces(List.of(pieceId))).thenReturn(List.of(
                new QcExecutionRepository.NextOperationCandidateRow(pieceId, nextOpId, UUID.randomUUID(), 2, "IN_HOUSE")));

        ExceptionExecutionRepository execRepo = Mockito.mock(ExceptionExecutionRepository.class);
        when(execRepo.resolveReturnOnQcPass(List.of(opId), ACTOR_ID, NOW)).thenReturn(Set.of(pieceId));
        DailyPriorityEntryCompletionPort completionPort = Mockito.mock(DailyPriorityEntryCompletionPort.class);

        QcExecutionService svc = buildService(repo, execRepo, Mockito.mock(QcExceptionService.class), completionPort);
        SubmitQcPieceOperationsResponse res = svc.submit(
                new SubmitQcPieceOperationsRequest(SC_PRODUCT_ID, SNAPSHOT_STEP_ID, List.of(new SubmitRowRef(opId, 1L))),
                "key-inhouse", actor());

        assertEquals(1, res.submittedCount());
        assertEquals("PASSED", res.submittedPieces().get(0).status());
        assertEquals("IN_PRODUCTION", res.submittedPieces().get(0).pieceStatus());
        assertEquals(nextOpId, res.submittedPieces().get(0).nextReadyPieceOperationId());

        InOrder order = inOrder(repo, execRepo, completionPort);
        order.verify(repo).markPieceOperationsQcDecided(anyList(), eq(false), eq(ACTOR_ID), eq(NOW));
        order.verify(repo).markQcInspectionsDecided(anyList(), eq(NOW));
        order.verify(execRepo).resolveReturnOnQcPass(List.of(opId), ACTOR_ID, NOW);
        order.verify(repo).findNextPendingOperationsForPieces(List.of(pieceId));
        order.verify(repo).markPieceOperationsReady(List.of(nextOpId));
        order.verify(repo).updatePiecesStatus(
                List.of(new QcExecutionRepository.QcPieceStatusUpdate(pieceId, "IN_PRODUCTION")), NOW);
        order.verify(completionPort).markDoneIfCompleted(SC_PRODUCT_ID, SNAPSHOT_STEP_ID, ACTOR_ID, NOW);
    }

    @Test
    void passOfFailedStepWithNextVendorStepResumesToInProductionAndKeepsVendorPending() {
        UUID opId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();

        QcExecutionRepository repo = mockBaseRepo(List.of(opRow(opId, pieceId, "IN_PRODUCTION_REWORK")), List.of());
        when(repo.findNextPendingOperationsForPieces(List.of(pieceId))).thenReturn(List.of(
                new QcExecutionRepository.NextOperationCandidateRow(pieceId, UUID.randomUUID(), UUID.randomUUID(), 2, "VENDOR")));

        ExceptionExecutionRepository execRepo = Mockito.mock(ExceptionExecutionRepository.class);
        when(execRepo.resolveReturnOnQcPass(List.of(opId), ACTOR_ID, NOW)).thenReturn(Set.of(pieceId));

        QcExecutionService svc = buildService(repo, execRepo, Mockito.mock(QcExceptionService.class), null);
        SubmitQcPieceOperationsResponse res = svc.submit(
                new SubmitQcPieceOperationsRequest(SC_PRODUCT_ID, SNAPSHOT_STEP_ID, List.of(new SubmitRowRef(opId, 1L))),
                "key-vendor", actor());

        assertEquals("IN_PRODUCTION", res.submittedPieces().get(0).pieceStatus());
        assertNull(res.submittedPieces().get(0).nextReadyPieceOperationId());
        verify(repo, never()).markPieceOperationsReady(anyList());
    }

    @Test
    void passOfFailedStepWithNoNextStepCompletesPiece() {
        UUID opId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();

        QcExecutionRepository repo = mockBaseRepo(List.of(opRow(opId, pieceId, "IN_PRODUCTION_REWORK")), List.of());
        when(repo.findNextPendingOperationsForPieces(List.of(pieceId))).thenReturn(List.of());
        when(repo.findPiecesWithUnresolvedOperations(List.of(pieceId), List.of(opId))).thenReturn(List.of());

        ExceptionExecutionRepository execRepo = Mockito.mock(ExceptionExecutionRepository.class);
        when(execRepo.resolveReturnOnQcPass(List.of(opId), ACTOR_ID, NOW)).thenReturn(Set.of(pieceId));

        QcExecutionService svc = buildService(repo, execRepo, Mockito.mock(QcExceptionService.class), null);
        SubmitQcPieceOperationsResponse res = svc.submit(
                new SubmitQcPieceOperationsRequest(SC_PRODUCT_ID, SNAPSHOT_STEP_ID, List.of(new SubmitRowRef(opId, 1L))),
                "key-complete", actor());

        assertEquals("COMPLETED", res.submittedPieces().get(0).pieceStatus());
        verify(repo).updatePiecesStatus(
                List.of(new QcExecutionRepository.QcPieceStatusUpdate(pieceId, "COMPLETED")), NOW);
    }

    @Test
    void passOfEarlierRewindStepKeepsExceptionExecutedAndPieceInRework() {
        UUID opId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID nextRewindOpId = UUID.randomUUID();

        QcExecutionRepository repo = mockBaseRepo(List.of(opRow(opId, pieceId, "IN_PRODUCTION_REWORK")), List.of());
        when(repo.findNextPendingOperationsForPieces(List.of(pieceId))).thenReturn(List.of(
                new QcExecutionRepository.NextOperationCandidateRow(pieceId, nextRewindOpId, UUID.randomUUID(), 2, "IN_HOUSE")));

        ExceptionExecutionRepository execRepo = Mockito.mock(ExceptionExecutionRepository.class);
        when(execRepo.resolveReturnOnQcPass(List.of(opId), ACTOR_ID, NOW)).thenReturn(Set.of());

        QcExecutionService svc = buildService(repo, execRepo, Mockito.mock(QcExceptionService.class), null);
        SubmitQcPieceOperationsResponse res = svc.submit(
                new SubmitQcPieceOperationsRequest(SC_PRODUCT_ID, SNAPSHOT_STEP_ID, List.of(new SubmitRowRef(opId, 1L))),
                "key-earlier", actor());

        assertEquals("IN_PRODUCTION_REWORK", res.submittedPieces().get(0).pieceStatus());
        assertEquals(nextRewindOpId, res.submittedPieces().get(0).nextReadyPieceOperationId());
        verify(repo).markPieceOperationsReady(List.of(nextRewindOpId));
        verify(repo, never()).updatePiecesStatus(anyList(), any());
    }

    @Test
    void failOfFailedStepAndEarlierRewindStepResolvesPreviousAndCreatesNewOpenException() {
        UUID failedStepOpId = UUID.randomUUID();
        UUID earlierRewindOpId = UUID.randomUUID();
        UUID piece1 = UUID.randomUUID();
        UUID piece2 = UUID.randomUUID();
        UUID siblingPiece = UUID.randomUUID();
        UUID siblingOp = UUID.randomUUID();

        QcExecutionRepository repo = mockBaseRepo(
                List.of(
                        opRow(failedStepOpId, piece1, "IN_PRODUCTION_REWORK"),
                        opRow(earlierRewindOpId, piece2, "IN_PRODUCTION_REWORK")),
                List.of(
                        failVal(failedStepOpId),
                        failVal(earlierRewindOpId)));

        ExceptionExecutionRepository execRepo = Mockito.mock(ExceptionExecutionRepository.class);
        QcExceptionService qcExSvc = Mockito.mock(QcExceptionService.class);

        QcExecutionService svc = buildService(repo, execRepo, qcExSvc, null);
        SubmitQcPieceOperationsResponse res = svc.submit(
                new SubmitQcPieceOperationsRequest(SC_PRODUCT_ID, SNAPSHOT_STEP_ID, List.of(
                        new SubmitRowRef(failedStepOpId, 1L),
                        new SubmitRowRef(earlierRewindOpId, 1L))),
                "key-fail-both", actor());

        assertEquals(2, res.submittedCount());
        assertEquals("FAILED", res.submittedPieces().get(0).status());
        assertEquals("ON_HOLD_QC_FAILED", res.submittedPieces().get(0).pieceStatus());
        assertEquals("ON_HOLD_QC_FAILED", res.submittedPieces().get(1).pieceStatus());

        InOrder order = inOrder(repo, execRepo, qcExSvc);
        order.verify(repo).markPieceOperationsQcDecided(anyList(), eq(false), eq(ACTOR_ID), eq(NOW));
        order.verify(repo).markQcInspectionsDecided(anyList(), eq(NOW));
        order.verify(execRepo).resolveReturnOnQcFail(List.of(failedStepOpId, earlierRewindOpId), ACTOR_ID, NOW);
        order.verify(qcExSvc).createForFailedOperations(List.of(failedStepOpId, earlierRewindOpId), ACTOR_ID, NOW);
        order.verify(repo).updatePiecesStatus(
                List.of(
                        new QcExecutionRepository.QcPieceStatusUpdate(piece1, "ON_HOLD_QC_FAILED"),
                        new QcExecutionRepository.QcPieceStatusUpdate(piece2, "ON_HOLD_QC_FAILED")),
                NOW);
        verify(execRepo, never()).resolveReturnOnQcFail(List.of(siblingOp), ACTOR_ID, NOW);
        assertFalse(res.submittedPieces().stream()
                .map(SubmitQcPieceOperationsResponse.SubmittedPieceItem::pieceId)
                .toList()
                .contains(siblingPiece));
    }

    @Test
    void mixedBatchPassAndFailAndNormalFlowUnchanged() {
        UUID reworkPassOp = UUID.randomUUID();
        UUID reworkFailOp = UUID.randomUUID();
        UUID normalPassOp = UUID.randomUUID();
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        UUID p3 = UUID.randomUUID();

        QcExecutionRepository repo = mockBaseRepo(
                List.of(
                        opRow(reworkPassOp, p1, "IN_PRODUCTION_REWORK"),
                        opRow(reworkFailOp, p2, "IN_PRODUCTION_REWORK"),
                        opRow(normalPassOp, p3, "IN_PRODUCTION")),
                List.of(
                        passVal(reworkPassOp),
                        failVal(reworkFailOp),
                        passVal(normalPassOp)));

        when(repo.findNextPendingOperationsForPieces(List.of(p1, p3))).thenReturn(List.of());
        when(repo.findPiecesWithUnresolvedOperations(List.of(p1, p3), List.of(reworkPassOp, normalPassOp))).thenReturn(List.of());

        ExceptionExecutionRepository execRepo = Mockito.mock(ExceptionExecutionRepository.class);
        when(execRepo.resolveReturnOnQcPass(List.of(reworkPassOp), ACTOR_ID, NOW)).thenReturn(Set.of(p1));

        QcExecutionService svc = buildService(repo, execRepo, Mockito.mock(QcExceptionService.class), null);
        SubmitQcPieceOperationsResponse res = svc.submit(
                new SubmitQcPieceOperationsRequest(SC_PRODUCT_ID, SNAPSHOT_STEP_ID, List.of(
                        new SubmitRowRef(reworkPassOp, 1L),
                        new SubmitRowRef(reworkFailOp, 1L),
                        new SubmitRowRef(normalPassOp, 1L))),
                "key-mixed", actor());

        assertEquals(3, res.submittedCount());
        verify(execRepo).resolveReturnOnQcPass(List.of(reworkPassOp), ACTOR_ID, NOW);
        verify(execRepo).resolveReturnOnQcFail(List.of(reworkFailOp), ACTOR_ID, NOW);

        QcExecutionRepository normalRepo = mockBaseRepo(List.of(opRow(normalPassOp, p3, "IN_PRODUCTION")), List.of());
        when(normalRepo.findNextPendingOperationsForPieces(List.of(p3))).thenReturn(List.of());
        when(normalRepo.findPiecesWithUnresolvedOperations(List.of(p3), List.of(normalPassOp))).thenReturn(List.of());
        ExceptionExecutionRepository normalExecRepo = Mockito.mock(ExceptionExecutionRepository.class);
        QcExecutionService normalSvc = buildService(normalRepo, normalExecRepo, Mockito.mock(QcExceptionService.class), null);
        normalSvc.submit(
                new SubmitQcPieceOperationsRequest(SC_PRODUCT_ID, SNAPSHOT_STEP_ID, List.of(new SubmitRowRef(normalPassOp, 1L))),
                "key-normal", actor());
        verify(normalExecRepo, never()).resolveReturnOnQcPass(anyList(), any(), any());
        verify(normalExecRepo, never()).resolveReturnOnQcFail(anyList(), any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void sqlStatementCountIsConstant1ForPassAnd1ForFailFor1And150Pieces() throws Exception {
        JdbcTemplate jdbc = Mockito.mock(JdbcTemplate.class);
        Connection conn = Mockito.mock(Connection.class);
        PreparedStatement ps = Mockito.mock(PreparedStatement.class);
        AtomicInteger passSqlCount = new AtomicInteger();
        AtomicInteger failSqlCount = new AtomicInteger();

        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class))).thenAnswer(inv -> {
            PreparedStatementCreator psc = inv.getArgument(0);
            Mockito.reset(conn, ps);
            when(conn.prepareStatement(anyString())).thenAnswer(psInv -> {
                passSqlCount.incrementAndGet();
                return ps;
            });
            when(conn.createArrayOf(anyString(), any(Object[].class))).thenReturn(Mockito.mock(Array.class));
            psc.createPreparedStatement(conn);
            return List.of(UUID.randomUUID());
        });

        when(jdbc.update(any(PreparedStatementCreator.class))).thenAnswer(inv -> {
            PreparedStatementCreator psc = inv.getArgument(0);
            Mockito.reset(conn, ps);
            when(conn.prepareStatement(anyString())).thenAnswer(psInv -> {
                failSqlCount.incrementAndGet();
                return ps;
            });
            when(conn.createArrayOf(anyString(), any(Object[].class))).thenReturn(Mockito.mock(Array.class));
            psc.createPreparedStatement(conn);
            return 1;
        });

        ObjectProvider<JdbcTemplate> provider = Mockito.mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(jdbc);
        JdbcExceptionExecutionRepository repo = new JdbcExceptionExecutionRepository(provider);

        repo.resolveReturnOnQcPass(List.of(UUID.randomUUID()), ACTOR_ID, NOW);
        assertEquals(1, passSqlCount.get());
        passSqlCount.set(0);
        repo.resolveReturnOnQcPass(nUuids(150), ACTOR_ID, NOW);
        assertEquals(1, passSqlCount.get());

        repo.resolveReturnOnQcFail(List.of(UUID.randomUUID()), ACTOR_ID, NOW);
        assertEquals(1, failSqlCount.get());
        failSqlCount.set(0);
        repo.resolveReturnOnQcFail(nUuids(150), ACTOR_ID, NOW);
        assertEquals(1, failSqlCount.get());
    }

    private static List<UUID> nUuids(int n) {
        List<UUID> ids = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            ids.add(UUID.randomUUID());
        }
        return ids;
    }

    private static AuthenticatedUser actor() {
        return new AuthenticatedUser(ACTOR_ID, "qc1", List.of("QC"), false);
    }

    private static QcExecutionRepository.QcPieceOperationRow opRow(UUID opId, UUID pieceId, String pieceStatus) {
        return new QcExecutionRepository.QcPieceOperationRow(
                opId, SC_ID, pieceId, SC_PRODUCT_ID, SNAPSHOT_STEP_ID, 1,
                "SC-1/P/001", "QC_IN_PROGRESS", pieceStatus, ACTOR_ID, "qc1", NOW, null, null, 1L,
                UUID.randomUUID(), null, null, "PASSED", Set.of());
    }

    private static QcExecutionRepository.MeasurementValueRow failVal(UUID opId) {
        return new QcExecutionRepository.MeasurementValueRow(
                UUID.randomUUID(), UUID.randomUUID(), opId, PARAM_ID, QcValueStatus.DRAFT,
                new BigDecimal("99.0"), null, null, null, null, null, null, NOW, ACTOR_ID, null, null);
    }

    private static QcExecutionRepository.MeasurementValueRow passVal(UUID opId) {
        return new QcExecutionRepository.MeasurementValueRow(
                UUID.randomUUID(), UUID.randomUUID(), opId, PARAM_ID, QcValueStatus.DRAFT,
                new BigDecimal("10.2"), null, null, null, null, null, null, NOW, ACTOR_ID, null, null);
    }

    private static QcExecutionRepository mockBaseRepo(
            List<QcExecutionRepository.QcPieceOperationRow> rows,
            List<QcExecutionRepository.MeasurementValueRow> values) {
        QcExecutionRepository repo = Mockito.mock(QcExecutionRepository.class);
        when(repo.lockStepContext(SC_PRODUCT_ID, SNAPSHOT_STEP_ID)).thenReturn(Optional.of(
                new QcExecutionRepository.QcStepContextRow(
                        SC_ID, SC_PRODUCT_ID, SNAPSHOT_STEP_ID, OPERATION_ID, SECTION_ID, "IN_HOUSE", "ACTIVE")));
        when(repo.lockPieceOperationsForQcGrid(anyList())).thenReturn(rows);
        when(repo.findStepParameterSpecs(SNAPSHOT_STEP_ID)).thenReturn(
                values.isEmpty()
                        ? List.of()
                        : List.of(new QcExecutionRepository.QcStepParameterSpecRow(
                                PARAM_ID, "P1", "Dia", "DYNAMIC", "NUMERIC", false,
                                null, null, null,
                                new BigDecimal("10.0"), new BigDecimal("10.2"), new BigDecimal("10.5"), null)));
        when(repo.findMeasurementValuesByPieceOperationIds(anyList())).thenReturn(values);
        when(repo.markPieceOperationsQcDecided(anyList(), anyBoolean(), eq(ACTOR_ID), eq(NOW))).thenReturn(rows.size());
        when(repo.markQcInspectionsDecided(anyList(), eq(NOW))).thenReturn(rows.size());
        return repo;
    }

    private static QcExecutionService buildService(
            QcExecutionRepository repo,
            ExceptionExecutionRepository execRepo,
            QcExceptionService qcExceptionService,
            DailyPriorityEntryCompletionPort completionPort) {
        SectionScopeResolver scopeResolver = Mockito.mock(SectionScopeResolver.class);
        when(scopeResolver.resolve(any(), any())).thenReturn(SectionScope.all());
        PlatformTransactionManager txMgr = Mockito.mock(PlatformTransactionManager.class);
        when(txMgr.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        return new QcExecutionService(
                repo,
                scopeResolver,
                null,
                Mockito.mock(AuditService.class),
                null,
                Clock.fixed(NOW, ZoneOffset.UTC),
                null,
                null,
                null,
                null,
                new TransactionTemplate(txMgr),
                completionPort,
                qcExceptionService,
                execRepo);
    }
}
