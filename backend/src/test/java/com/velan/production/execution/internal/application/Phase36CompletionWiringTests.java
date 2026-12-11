package com.velan.production.execution.internal.application;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.execution.api.CompletionRecalculationPort;
import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.execution.internal.domain.operationcontrol.BypassCommand;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlRepository;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlResult;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlType;
import com.velan.production.execution.internal.domain.operationcontrol.ReopenCommand;
import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.SubmitQcPieceOperationsRequest;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.application.ContinueExecutionService;
import com.velan.production.quality.internal.application.QcExecutionService;
import com.velan.production.quality.internal.domain.ContinueExecutionPort;
import com.velan.production.quality.internal.domain.QcExecutionRepository;
import com.velan.production.quality.internal.domain.QcValueStatus;
import com.velan.production.quality.internal.infrastructure.JdbcContinueExecutionRepository;
import com.velan.production.order.api.StepTolerancesReadPort;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.shared.security.SectionScope;
import com.velan.production.shared.security.SectionScopeResolver;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.json.JsonMapper;

class Phase36CompletionWiringTests {

    private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final AuthenticatedUser ACTOR = new AuthenticatedUser(
            UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"),
            "pm@velan.test",
            List.of("PM"),
            false);
    private static final String VALID_REASON = "Re-measure bore diameter per PM check";

    private record PieceChange(UUID pieceId, UUID scId, String fromStatus, String toStatus) {
    }

    @Test
    @SuppressWarnings("unchecked")
    void continueSingleResumesToInProductionAndCallsEngineOnce() throws Exception {
        UUID exceptionId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        QcExecutionRepository qcRepository = mock(QcExecutionRepository.class);
        ObjectProvider<JdbcTemplate> jdbcProvider = mock(ObjectProvider.class);
        when(jdbcProvider.getIfAvailable()).thenReturn(jdbc);
        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class))).thenReturn(List.of(
                lockedContinueRow(exceptionId, scId, pieceId, operationId)));
        when(jdbc.update(any(PreparedStatementCreator.class))).thenReturn(1);

        JdbcContinueExecutionRepository repository =
                new JdbcContinueExecutionRepository(jdbcProvider, qcRepository);
        repository.executeContinueBulkWithContext(
                List.of(new ExceptionExecutionCommand(exceptionId, ExecutionType.CONTINUE, null, null, null, 1L)),
                ACTOR.userId(),
                NOW);

        ArgumentCaptor<List<QcExecutionRepository.QcPieceStatusUpdate>> statusUpdates =
                ArgumentCaptor.forClass(List.class);
        verify(qcRepository).updatePiecesStatus(statusUpdates.capture(), eq(NOW));
        assertEquals(List.of(new QcExecutionRepository.QcPieceStatusUpdate(pieceId, "IN_PRODUCTION")),
                statusUpdates.getValue());
        String continueSource = Files.readString(Path.of(
                "src/main/java/com/velan/production/quality/internal/infrastructure/JdbcContinueExecutionRepository.java"));
        assertFalse(continueSource.contains("'COMPLETED'"));

        ContinueExecutionPort continuePort = mock(ContinueExecutionPort.class);
        CompletionRecalculationPort completionPort = mock(CompletionRecalculationPort.class);
        ExceptionExecutionResult result = continueResult(exceptionId, pieceId, ACTOR.userId());
        when(continuePort.executeContinueBulkWithContext(anyList(), eq(ACTOR.userId()), any()))
                .thenReturn(List.of(new ContinueExecutionPort.ContinueOutcome(result, null, null)));
        ContinueExecutionService service = continueService(continuePort, completionPort);

        service.execute(
                new ExceptionExecutionCommand(exceptionId, ExecutionType.CONTINUE, null, null, null, 1L),
                "continue-one",
                ACTOR);

        var ordered = inOrder(continuePort, completionPort);
        ordered.verify(continuePort).executeContinueBulkWithContext(anyList(), eq(ACTOR.userId()), any());
        ordered.verify(completionPort).recalculateForPieces(List.of(pieceId), ACTOR.userId());
    }

    @Test
    void continueBulk150CallsEngineExactlyOnceWithAllPieceIds() throws Exception {
        ContinueExecutionPort continuePort = mock(ContinueExecutionPort.class);
        CompletionRecalculationPort completionPort = mock(CompletionRecalculationPort.class);
        List<ExceptionExecutionCommand> commands = new ArrayList<>(150);
        List<ContinueExecutionPort.ContinueOutcome> outcomes = new ArrayList<>(150);
        List<UUID> pieceIds = new ArrayList<>(150);
        for (int i = 0; i < 150; i++) {
            UUID exceptionId = UUID.randomUUID();
            UUID pieceId = UUID.randomUUID();
            commands.add(new ExceptionExecutionCommand(exceptionId, ExecutionType.CONTINUE, null, null, null, 1L));
            outcomes.add(new ContinueExecutionPort.ContinueOutcome(
                    continueResult(exceptionId, pieceId, ACTOR.userId()), null, null));
            pieceIds.add(pieceId);
        }
        when(continuePort.executeContinueBulkWithContext(anyList(), eq(ACTOR.userId()), any()))
                .thenReturn(outcomes);

        continueService(continuePort, completionPort).executeBulk(commands, "continue-150", ACTOR);

        verify(completionPort, times(1)).recalculateForPieces(pieceIds, ACTOR.userId());
    }

    @Test
    void reopenCompletedPieceCallsEngineOnce() throws Exception {
        UUID pieceId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        OperationControlRepository repository = mock(OperationControlRepository.class);
        CompletionRecalculationPort completionPort = mock(CompletionRecalculationPort.class);
        OperationControlResult result = new OperationControlResult(
                OperationControlType.REOPEN, List.of(pieceId), List.of(operationId), List.of(), List.of());
        when(repository.reopenWithContext(any(ReopenCommand.class), eq(ACTOR.userId()), any()))
                .thenReturn(new OperationControlRepository.OperationControlOutcome(result, List.of()));
        OperationReopenService service = new OperationReopenService(
                repository, mock(AuditService.class), null, null, null, FIXED_CLOCK);
        injectCompletionPort(service, completionPort);

        service.execute(new ReopenCommand(List.of(operationId), null, null, VALID_REASON), ACTOR);

        verify(completionPort, times(1)).recalculateForPieces(List.of(pieceId), ACTOR.userId());
    }

    @Test
    void bypassProductLine150CallsEngineExactlyOnce() throws Exception {
        UUID scProductId = UUID.randomUUID();
        UUID snapshotStepId = UUID.randomUUID();
        List<UUID> pieceIds = randomIds(150);
        List<UUID> operationIds = randomIds(150);
        OperationControlRepository repository = mock(OperationControlRepository.class);
        CompletionRecalculationPort completionPort = mock(CompletionRecalculationPort.class);
        OperationControlResult result = new OperationControlResult(
                OperationControlType.BYPASS, pieceIds, operationIds, List.of(), List.of());
        when(repository.bypassWithContext(any(BypassCommand.class), eq(ACTOR.userId()), any()))
                .thenReturn(new OperationControlRepository.OperationControlOutcome(result, List.of()));
        OperationBypassService service = new OperationBypassService(
                repository,
                mock(AuditService.class),
                null,
                null,
                null,
                JsonMapper.builder().build(),
                FIXED_CLOCK);
        injectCompletionPort(service, completionPort);

        service.execute(new BypassCommand(null, scProductId, snapshotStepId, VALID_REASON), ACTOR);

        verify(completionPort, times(1)).recalculateForPieces(pieceIds, ACTOR.userId());
    }

    @Test
    void qcSubmitPassCallsEngineExactlyOnce() throws Exception {
        QcExecutionRepository repository = mock(QcExecutionRepository.class);
        CompletionRecalculationPort completionPort = mock(CompletionRecalculationPort.class);
        UUID scId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        AuthenticatedUser qcActor = new AuthenticatedUser(
                UUID.randomUUID(), "qc@velan.test", List.of("QC"), false);
        QcExecutionService service = qcService(repository, completionPort);
        stubPassingQcSubmit(repository, scId, productId, stepId, pieceId, operationId, qcActor);

        service.submit(
                new SubmitQcPieceOperationsRequest(
                        productId,
                        stepId,
                        List.of(new SubmitQcPieceOperationsRequest.SubmitRowRef(operationId, 1L))),
                "qc-pass",
                qcActor);

        verify(completionPort, times(1)).recalculateForPieces(List.of(pieceId), qcActor.userId());
    }

    @Test
    void engineInsertsOnlyTheTwoChangedPieceEventsWithCorrectTransitions() {
        UUID actorId = UUID.randomUUID();
        PieceChange completes = new PieceChange(
                UUID.randomUUID(), UUID.randomUUID(), "IN_PRODUCTION", "COMPLETED");
        PieceChange reopens = new PieceChange(
                UUID.randomUUID(), UUID.randomUUID(), "COMPLETED", "IN_PRODUCTION");
        UUID unchangedPieceId = UUID.randomUUID();
        JdbcTemplate jdbc = engineJdbc(List.of(completes, reopens));

        new OptionBCompletionService(jdbc, mock(org.springframework.context.ApplicationEventPublisher.class))
                .recalculateForPieces(List.of(completes.pieceId(), reopens.pieceId(), unchangedPieceId), actorId);

        ArgumentCaptor<Object[]> insertParameters = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(contains("INSERT INTO piece_events"), insertParameters.capture());
        Object[] parameters = insertParameters.getValue();
        assertEquals(actorId, parameters[0]);
        assertArrayEquals(new UUID[]{completes.scId(), reopens.scId()}, (UUID[]) parameters[1]);
        assertArrayEquals(new UUID[]{completes.pieceId(), reopens.pieceId()}, (UUID[]) parameters[2]);
        assertArrayEquals(new String[]{"IN_PRODUCTION", "COMPLETED"}, (String[]) parameters[3]);
        assertArrayEquals(new String[]{"COMPLETED", "IN_PRODUCTION"}, (String[]) parameters[4]);
        String pieceUpdateSql = mockingDetails(jdbc).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("query"))
                .map(invocation -> (String) invocation.getArgument(0))
                .filter(sql -> sql.contains("WITH previous"))
                .findFirst()
                .orElseThrow();
        assertTrue(pieceUpdateSql.contains(
                "RETURNING p.id, p.sc_id, previous.old_status AS old_status, p.status AS new_status"));
        String eventSql = mockingDetails(jdbc).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("update"))
                .map(invocation -> (String) invocation.getArgument(0))
                .filter(sql -> sql.contains("INSERT INTO piece_events"))
                .findFirst()
                .orElseThrow();
        assertTrue(eventSql.contains("'PIECE_COMPLETED'"));
        assertTrue(eventSql.contains("'PIECE_REOPENED'"));
    }

    @Test
    void engineSkipsPieceEventsWhenNoStatusChanges() {
        JdbcTemplate jdbc = engineJdbc(List.of());

        new OptionBCompletionService(jdbc, mock(org.springframework.context.ApplicationEventPublisher.class))
                .recalculateForPieces(List.of(UUID.randomUUID()), UUID.randomUUID());

        verify(jdbc, never()).update(contains("INSERT INTO piece_events"), any(Object[].class));
    }

    @Test
    void engineUsesFourStatementsForOneAnd150PiecesWhenRowsChange() {
        List<PieceChange> oneChange = List.of(new PieceChange(
                UUID.randomUUID(), UUID.randomUUID(), "IN_PRODUCTION", "COMPLETED"));
        List<PieceChange> bulkChanges = new ArrayList<>(150);
        for (int i = 0; i < 150; i++) {
            bulkChanges.add(new PieceChange(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    i % 2 == 0 ? "IN_PRODUCTION" : "COMPLETED",
                    i % 2 == 0 ? "COMPLETED" : "IN_PRODUCTION"));
        }

        assertEquals(4, runEngineAndCountStatements(randomIds(1), oneChange));
        assertEquals(4, runEngineAndCountStatements(randomIds(150), bulkChanges));
    }

    private static ContinueExecutionService continueService(
            ContinueExecutionPort repository, CompletionRecalculationPort completionPort) throws Exception {
        ContinueExecutionService service = new ContinueExecutionService(
                repository,
                null,
                null,
                mock(AuditService.class),
                JsonMapper.builder().build(),
                FIXED_CLOCK);
        injectCompletionPort(service, completionPort);
        return service;
    }

    private static ExceptionExecutionResult continueResult(UUID exceptionId, UUID pieceId, UUID actorId) {
        return new ExceptionExecutionResult(
                exceptionId,
                pieceId,
                ExecutionType.CONTINUE,
                QcExceptionStatus.RESOLVED,
                null,
                null,
                null,
                null,
                actorId,
                NOW,
                2L);
    }

    private static QcExecutionService qcService(
            QcExecutionRepository repository, CompletionRecalculationPort completionPort) throws Exception {
        SectionScopeResolver scopeResolver = mock(SectionScopeResolver.class);
        when(scopeResolver.resolve(any(), any())).thenReturn(SectionScope.all());
        StepTolerancesReadPort tolerances = mock(StepTolerancesReadPort.class);
        when(tolerances.getStepTolerances(any())).thenReturn(List.of());
        QcExecutionService service = new QcExecutionService(
                repository,
                scopeResolver,
                null,
                mock(AuditService.class),
                JsonMapper.builder().build(),
                FIXED_CLOCK,
                tolerances,
                null,
                null,
                null,
                null,
                mock(DailyPriorityEntryCompletionPort.class),
                mock(com.velan.production.quality.internal.application.QcExceptionService.class));
        injectCompletionPort(service, completionPort);
        return service;
    }

    private static void stubPassingQcSubmit(
            QcExecutionRepository repository,
            UUID scId,
            UUID productId,
            UUID stepId,
            UUID pieceId,
            UUID operationId,
            AuthenticatedUser actor) {
        UUID parameterId = UUID.randomUUID();
        UUID inspectionId = UUID.randomUUID();
        when(repository.lockStepContext(productId, stepId)).thenReturn(java.util.Optional.of(
                new QcExecutionRepository.QcStepContextRow(
                        scId, productId, stepId, UUID.randomUUID(), UUID.randomUUID(), "QC", "ACTIVE")));
        when(repository.lockPieceOperationsForQcGrid(List.of(operationId))).thenReturn(List.of(
                new QcExecutionRepository.QcPieceOperationRow(
                        operationId, scId, pieceId, productId, stepId, 10, "SN-01",
                        "QC_IN_PROGRESS", "IN_PRODUCTION", actor.userId(), "qc", NOW, null, null, 1L,
                        inspectionId, null, null, "PASSED", java.util.Set.of())));
        when(repository.findStepParameterSpecs(stepId)).thenReturn(List.of(
                new QcExecutionRepository.QcStepParameterSpecRow(
                        parameterId, "CHK", "Check", "STATIC", "YES_NO", false,
                        null, Boolean.TRUE, null, null, null, null, null)));
        when(repository.findMeasurementValuesByPieceOperationIds(List.of(operationId))).thenReturn(List.of(
                new QcExecutionRepository.MeasurementValueRow(
                        UUID.randomUUID(), inspectionId, operationId, parameterId, QcValueStatus.DRAFT,
                        null, Boolean.TRUE, null, null, null, null, "PASS", NOW, actor.userId(), null, null)));
        when(repository.lockPiecesByIdOrder(List.of(pieceId))).thenReturn(List.of(
                new QcExecutionRepository.QcPieceLockRow(pieceId, scId, productId, "IN_PRODUCTION", 1L)));
        when(repository.markPieceOperationsQcDecided(any(), anyBoolean(), any(), any())).thenReturn(1);
        when(repository.markQcInspectionsDecided(any(), any())).thenReturn(1);
        when(repository.findNextPendingOperationsForPieces(List.of(pieceId))).thenReturn(List.of());
        when(repository.findPiecesWithUnresolvedOperations(List.of(pieceId), List.of())).thenReturn(List.of(pieceId));
    }

    private static JdbcTemplate engineJdbc(List<PieceChange> changes) {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenAnswer(invocation -> mapQueryRows(invocation, changes));
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        return jdbc;
    }

    private static List<?> mapQueryRows(InvocationOnMock invocation, List<PieceChange> changes) throws Exception {
        String sql = invocation.getArgument(0);
        if (!sql.contains("WITH previous")) {
            return List.of();
        }
        RowMapper<?> mapper = invocation.getArgument(1);
        List<Object> rows = new ArrayList<>(changes.size());
        for (int i = 0; i < changes.size(); i++) {
            PieceChange change = changes.get(i);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getObject("id", UUID.class)).thenReturn(change.pieceId());
            when(rs.getObject("sc_id", UUID.class)).thenReturn(change.scId());
            when(rs.getString("old_status")).thenReturn(change.fromStatus());
            when(rs.getString("new_status")).thenReturn(change.toStatus());
            rows.add(mapper.mapRow(rs, i));
        }
        return rows;
    }

    private static int runEngineAndCountStatements(List<UUID> pieceIds, List<PieceChange> changes) {
        JdbcTemplate jdbc = engineJdbc(changes);
        new OptionBCompletionService(jdbc, mock(org.springframework.context.ApplicationEventPublisher.class))
                .recalculateForPieces(pieceIds, UUID.randomUUID());
        return (int) mockingDetails(jdbc).getInvocations().stream()
                .filter(invocation -> List.of("query", "queryForList", "update")
                        .contains(invocation.getMethod().getName()))
                .count();
    }

    private static Object lockedContinueRow(UUID exceptionId, UUID scId, UUID pieceId, UUID operationId)
            throws Exception {
        Constructor<?> constructor = Class.forName(
                        JdbcContinueExecutionRepository.class.getName() + "$LockedContinueRow")
                .getDeclaredConstructor(
                        UUID.class, UUID.class, UUID.class, UUID.class, UUID.class, UUID.class,
                        String.class, long.class, String.class, String.class, String.class, String.class, String.class);
        constructor.setAccessible(true);
        return constructor.newInstance(
                exceptionId, scId, pieceId, operationId, UUID.randomUUID(), UUID.randomUUID(),
                "DECIDED", 1L, "ON_HOLD_QC_FAILED", "FAILED", "ACTIVE", "CONTINUE",
                "Concession approved after inspection review");
    }

    private static List<UUID> randomIds(int count) {
        List<UUID> ids = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ids.add(UUID.randomUUID());
        }
        return List.copyOf(ids);
    }

    private static void injectCompletionPort(Object service, CompletionRecalculationPort completionPort)
            throws Exception {
        Field field = service.getClass().getDeclaredField("completionRecalculationPort");
        field.setAccessible(true);
        field.set(service, completionPort);
    }
}
