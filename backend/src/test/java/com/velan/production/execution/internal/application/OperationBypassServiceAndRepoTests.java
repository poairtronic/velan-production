package com.velan.production.execution.internal.application;

import tools.jackson.databind.ObjectMapper;
import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.execution.internal.domain.operationcontrol.BypassCommand;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlResult;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlType;
import com.velan.production.execution.internal.infrastructure.JdbcOperationControlRepository;
import com.velan.production.quality.api.PieceOperationProgressionPort;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OperationBypassServiceAndRepoTests {

    private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");
    private static final String VALID_REASON = "Raw stock pre-machined by vendor";

    private JdbcTemplate jdbcTemplate;
    private PieceOperationProgressionPort progressionPort;
    private AuditService auditService;
    private DailyPriorityEntryCompletionPort dailyPriorityPort;
    private PermissionService permissionService;
    private OperationBypassService service;
    private AuthenticatedUser pmActor;
    private AtomicInteger sqlStatements;

    @BeforeEach
    void setUp() {
        jdbcTemplate = mock(JdbcTemplate.class);
        progressionPort = mock(PieceOperationProgressionPort.class);
        auditService = mock(AuditService.class);
        dailyPriorityPort = mock(DailyPriorityEntryCompletionPort.class);
        permissionService = mock(PermissionService.class);
        sqlStatements = new AtomicInteger(0);

        when(permissionService.has(OperationBypassService.PERMISSION_OPERATION_CONTROL)).thenReturn(true);
        pmActor = new AuthenticatedUser(UUID.randomUUID(), "pm@velan.local", List.of("PM"), false);

        JdbcOperationControlRepository repo = new JdbcOperationControlRepository(
                jdbcTemplate, progressionPort, new ObjectMapper());
        service = new OperationBypassService(
                repo, auditService, dailyPriorityPort, permissionService, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void bypassPendingMiddleStepDoesNotChangeNextReadiness() {
        RowSpec row = rowSpec("PENDING", "IN_HOUSE", false, "IN_PRODUCTION", "ACTIVE");
        stubLockByIds(List.of(row));
        stubUpdatesReturning(1);
        when(progressionPort.findPiecesWithUnresolvedOperations(any(), any())).thenReturn(List.of(row.pieceId));

        OperationControlResult res = service.execute(
                new BypassCommand(List.of(row.opId), null, null, VALID_REASON), pmActor);

        assertEquals(OperationControlType.BYPASS, res.controlType());
        assertEquals(List.of(row.opId), res.affectedPieceOperationIds());
        assertEquals(List.of(), res.completedPieceIds());
        verify(progressionPort, never()).findNextPendingOperationsForPieces(any());
        verify(progressionPort, never()).markPieceOperationsReady(any());
        verify(dailyPriorityPort).markDoneIfCompletedBatch(
                List.of(new DailyPriorityEntryCompletionPort.ProductStepKey(row.scProductId, row.stepId)),
                pmActor.userId(),
                NOW);
        verify(auditService).recordBatch(any(), any(), any());
    }

    @Test
    void bypassReadyStepReadiesNextInHouseStep() {
        RowSpec row = rowSpec("READY", "IN_HOUSE", false, "IN_PRODUCTION", "ACTIVE");
        UUID nextOpId = UUID.randomUUID();
        stubLockByIds(List.of(row));
        stubUpdatesReturning(1);
        when(progressionPort.findNextPendingOperationsForPieces(List.of(row.pieceId))).thenReturn(List.of(
                new PieceOperationProgressionPort.NextOperationCandidate(
                        row.pieceId, nextOpId, UUID.randomUUID(), 20, "IN_HOUSE")));
        when(progressionPort.findPiecesWithUnresolvedOperations(any(), any())).thenReturn(List.of(row.pieceId));

        service.execute(new BypassCommand(List.of(row.opId), null, null, VALID_REASON), pmActor);

        verify(progressionPort).markPieceOperationsReady(List.of(nextOpId));
    }

    @Test
    void bypassReadyStepLeavesNextVendorStepPending() {
        RowSpec row = rowSpec("READY", "IN_HOUSE", false, "IN_PRODUCTION", "ACTIVE");
        stubLockByIds(List.of(row));
        stubUpdatesReturning(1);
        when(progressionPort.findNextPendingOperationsForPieces(List.of(row.pieceId))).thenReturn(List.of(
                new PieceOperationProgressionPort.NextOperationCandidate(
                        row.pieceId, UUID.randomUUID(), UUID.randomUUID(), 20, "VENDOR")));
        when(progressionPort.findPiecesWithUnresolvedOperations(any(), any())).thenReturn(List.of(row.pieceId));

        service.execute(new BypassCommand(List.of(row.opId), null, null, VALID_REASON), pmActor);

        verify(progressionPort, never()).markPieceOperationsReady(any());
    }

    @Test
    void bypassLastOpenStepCompletesPieceAndMarksDailyPriorityDone() {
        RowSpec row = rowSpec("READY", "VENDOR", false, "IN_PRODUCTION", "ACTIVE");
        stubLockByIds(List.of(row));
        stubUpdatesReturning(1);
        when(progressionPort.findNextPendingOperationsForPieces(List.of(row.pieceId))).thenReturn(List.of());
        when(progressionPort.findPiecesWithUnresolvedOperations(any(), any())).thenReturn(List.of());

        OperationControlResult res = service.execute(
                new BypassCommand(List.of(row.opId), null, null, VALID_REASON), pmActor);

        assertEquals(List.of(row.pieceId), res.completedPieceIds());
        verify(dailyPriorityPort).markDoneIfCompletedBatch(
                List.of(new DailyPriorityEntryCompletionPort.ProductStepKey(row.scProductId, row.stepId)),
                pmActor.userId(),
                NOW);
    }

    @Test
    void bypassVendorWithinCapacitySucceeds() {
        RowSpec row = rowSpec("PENDING", "VENDOR", false, "IN_PRODUCTION", "ACTIVE");
        stubLockByIds(List.of(row));
        stubUpdatesReturning(1);
        when(progressionPort.findPiecesWithUnresolvedOperations(any(), any())).thenReturn(List.of(row.pieceId));

        OperationControlResult res = service.execute(
                new BypassCommand(List.of(row.opId), null, null, VALID_REASON), pmActor);
        assertEquals(List.of(row.opId), res.affectedPieceOperationIds());
    }

    @Test
    void bypassVendorBreakingCapacityThrows409() {
        RowSpec row = rowSpec("PENDING", "VENDOR", false, "IN_PRODUCTION", "ACTIVE");
        stubLockByIdsWithVendorGuard(List.of(row), List.of("product=" + row.scProductId + " step=" + row.stepId));

        assertThrows(ConflictException.class, () ->
                service.execute(new BypassCommand(List.of(row.opId), null, null, VALID_REASON), pmActor));
        verify(jdbcTemplate, never()).update(any(PreparedStatementCreator.class));
        verify(auditService, never()).recordBatch(any(), any(), any());
    }

    @Test
    void bypassVendorSqlCountIsConstantAtOneAndOneFiftyPieces() {
        int c1 = runVendorBypassBatchAndCountSql(1);
        int c150 = runVendorBypassBatchAndCountSql(150);
        assertEquals(c1, c150);
        assertTrue(c1 <= 8);
    }

    @Test
    void bypassQcStepThrows422() {
        RowSpec row = rowSpec("READY", "QC", false, "IN_PRODUCTION", "ACTIVE");
        stubLockByIds(List.of(row));

        assertThrows(BusinessRuleException.class, () ->
                service.execute(new BypassCommand(List.of(row.opId), null, null, VALID_REASON), pmActor));
        verify(jdbcTemplate, never()).update(any(PreparedStatementCreator.class));
    }

    @Test
    void bypassExtraProcessStepThrows422() {
        RowSpec row = rowSpec("READY", "IN_HOUSE", true, "IN_PRODUCTION", "ACTIVE");
        stubLockByIds(List.of(row));

        assertThrows(BusinessRuleException.class, () ->
                service.execute(new BypassCommand(List.of(row.opId), null, null, VALID_REASON), pmActor));
        verify(jdbcTemplate, never()).update(any(PreparedStatementCreator.class));
    }

    @Test
    void bypassInProgressOrPassedThrows409() {
        RowSpec inProg = rowSpec("OPENED", "IN_HOUSE", false, "IN_PRODUCTION", "ACTIVE");
        stubLockByIds(List.of(inProg));
        assertThrows(ConflictException.class, () ->
                service.execute(new BypassCommand(List.of(inProg.opId), null, null, VALID_REASON), pmActor));

        RowSpec passed = rowSpec("PASSED", "IN_HOUSE", false, "IN_PRODUCTION", "ACTIVE");
        stubLockByIds(List.of(passed));
        assertThrows(ConflictException.class, () ->
                service.execute(new BypassCommand(List.of(passed.opId), null, null, VALID_REASON), pmActor));
    }

    @Test
    void bypassPieceOnHoldQcFailedThrows409() {
        RowSpec onHold = rowSpec("PENDING", "IN_HOUSE", false, "ON_HOLD_QC_FAILED", "ACTIVE");
        stubLockByIds(List.of(onHold));

        assertThrows(ConflictException.class, () ->
                service.execute(new BypassCommand(List.of(onHold.opId), null, null, VALID_REASON), pmActor));
    }

    @Test
    void bypassSizeCardNotActiveThrows422() {
        RowSpec inactiveSc = rowSpec("PENDING", "IN_HOUSE", false, "IN_PRODUCTION", "DRAFT_INTAKE");
        stubLockByIds(List.of(inactiveSc));

        assertThrows(BusinessRuleException.class, () ->
                service.execute(new BypassCommand(List.of(inactiveSc.opId), null, null, VALID_REASON), pmActor));
    }

    @Test
    void bypassMixedBatchWithOneInvalidWritesNothing() {
        RowSpec valid = rowSpec("PENDING", "IN_HOUSE", false, "IN_PRODUCTION", "ACTIVE");
        RowSpec invalid = rowSpec("PASSED", "IN_HOUSE", false, "IN_PRODUCTION", "ACTIVE");
        stubLockByIds(List.of(valid, invalid));

        assertThrows(ConflictException.class, () -> service.execute(
                new BypassCommand(List.of(valid.opId, invalid.opId), null, null, VALID_REASON), pmActor));

        verify(jdbcTemplate, never()).update(any(PreparedStatementCreator.class));
        verify(auditService, never()).recordBatch(any(), any(), any());
    }

    @Test
    void bypassProductLineScopeUpdatesAllEligiblePieces() {
        UUID prodId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        RowSpec r1 = rowSpecForProduct(prodId, stepId, "PENDING", "IN_HOUSE", false, "IN_PRODUCTION", "ACTIVE");
        RowSpec r2 = rowSpecForProduct(prodId, stepId, "PENDING", "IN_HOUSE", false, "IN_PRODUCTION", "ACTIVE");
        stubLockByProductStep(List.of(r1, r2));
        stubUpdatesReturning(2);
        when(progressionPort.findPiecesWithUnresolvedOperations(any(), any())).thenReturn(List.of(r1.pieceId, r2.pieceId));

        OperationControlResult res = service.execute(
                new BypassCommand(null, prodId, stepId, VALID_REASON), pmActor);

        assertEquals(2, res.affectedPieceOperationIds().size());
        verify(dailyPriorityPort).markDoneIfCompletedBatch(
                List.of(new DailyPriorityEntryCompletionPort.ProductStepKey(prodId, stepId)),
                pmActor.userId(),
                NOW);
    }

    @Test
    void bypassReasonTooShortThrows422() {
        assertThrows(ValidationException.class, () -> service.execute(
                new BypassCommand(List.of(UUID.randomUUID()), null, null, "too short"), pmActor));
    }

    @Test
    void bypassSqlCountIsConstantAtOneAndOneFiftyPieces() {
        int count1 = runBypassBatchAndCountSql(1);
        int count150 = runBypassBatchAndCountSql(150);
        assertEquals(count1, count150);
    }

    @Test
    void bypassAllowedOnAwaitingMaterialPieceWhenNotCompleting() {
        RowSpec row = rowSpec("PENDING", "IN_HOUSE", false, "AWAITING_MATERIAL", "ACTIVE");
        stubLockByIds(List.of(row));
        stubUpdatesReturning(1);
        when(progressionPort.findPiecesWithUnresolvedOperations(any(), any())).thenReturn(List.of(row.pieceId));

        OperationControlResult res = service.execute(
                new BypassCommand(List.of(row.opId), null, null, VALID_REASON), pmActor);
        assertEquals(List.of(row.opId), res.affectedPieceOperationIds());
        assertEquals(List.of(), res.completedPieceIds());
    }

    @Test
    void bypassCompletingAwaitingMaterialPieceThrows409() {
        RowSpec row = rowSpec("PENDING", "IN_HOUSE", false, "AWAITING_MATERIAL", "ACTIVE");
        stubLockByIds(List.of(row));
        stubUpdatesReturning(1);
        when(progressionPort.findPiecesWithUnresolvedOperations(any(), any())).thenReturn(List.of());

        assertThrows(ConflictException.class, () ->
                service.execute(new BypassCommand(List.of(row.opId), null, null, VALID_REASON), pmActor));
    }

    @Test
    void bypassPieceInExtraProcessOrReworkThrows409() {
        RowSpec extra = rowSpec("PENDING", "IN_HOUSE", false, "IN_PRODUCTION_EXTRA_PROCESS", "ACTIVE");
        stubLockByIds(List.of(extra));
        assertThrows(ConflictException.class, () ->
                service.execute(new BypassCommand(List.of(extra.opId), null, null, VALID_REASON), pmActor));

        RowSpec rework = rowSpec("PENDING", "IN_HOUSE", false, "IN_PRODUCTION_REWORK", "ACTIVE");
        stubLockByIds(List.of(rework));
        assertThrows(ConflictException.class, () ->
                service.execute(new BypassCommand(List.of(rework.opId), null, null, VALID_REASON), pmActor));
    }

    @Test
    void bypassWorstCaseMixedBatchSqlCountIsConstantAtOneAndOneFiftyPieces() {
        int count1 = runWorstCaseBypassBatchAndCountSql(1);
        int count150 = runWorstCaseBypassBatchAndCountSql(150);
        assertEquals(count1, count150);
        assertEquals(7, count1);
    }

    private int runWorstCaseBypassBatchAndCountSql(int size) {
        sqlStatements.set(0);
        List<RowSpec> rows = new ArrayList<>(size);
        List<UUID> opIds = new ArrayList<>(size);
        UUID nextOpId = UUID.randomUUID();
        for (int i = 0; i < size; i++) {
            RowSpec r = rowSpec("READY", "IN_HOUSE", false, "IN_PRODUCTION", "ACTIVE");
            rows.add(r);
            opIds.add(r.opId);
        }
        stubLockByIds(rows);
        stubUpdatesReturning(size);
        org.mockito.Mockito.doAnswer(inv -> {
            sqlStatements.incrementAndGet();
            return List.of(new PieceOperationProgressionPort.NextOperationCandidate(
                    rows.getFirst().pieceId, nextOpId, UUID.randomUUID(), 20, "IN_HOUSE"));
        }).when(progressionPort).findNextPendingOperationsForPieces(any());
        org.mockito.Mockito.doAnswer(inv -> {
            sqlStatements.incrementAndGet();
            return 1;
        }).when(progressionPort).markPieceOperationsReady(any());
        org.mockito.Mockito.doAnswer(inv -> {
            sqlStatements.incrementAndGet();
            return List.of();
        }).when(progressionPort).findPiecesWithUnresolvedOperations(any(), any());

        service.execute(new BypassCommand(opIds, null, null, VALID_REASON), pmActor);
        return sqlStatements.get();
    }

    private int runBypassBatchAndCountSql(int size) {
        sqlStatements.set(0);
        List<RowSpec> rows = new ArrayList<>(size);
        List<UUID> opIds = new ArrayList<>(size);
        List<UUID> pieceIds = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            RowSpec r = rowSpec("READY", "IN_HOUSE", false, "IN_PRODUCTION", "ACTIVE");
            rows.add(r);
            opIds.add(r.opId);
            pieceIds.add(r.pieceId);
        }
        stubLockByIds(rows);
        stubUpdatesReturning(size);
        org.mockito.Mockito.doAnswer(inv -> {
            sqlStatements.incrementAndGet();
            return List.of();
        }).when(progressionPort).findNextPendingOperationsForPieces(any());
        org.mockito.Mockito.doAnswer(inv -> {
            sqlStatements.incrementAndGet();
            return pieceIds;
        }).when(progressionPort).findPiecesWithUnresolvedOperations(any(), any());

        service.execute(new BypassCommand(opIds, null, null, VALID_REASON), pmActor);
        return sqlStatements.get();
    }

    private int runVendorBypassBatchAndCountSql(int size) {
        sqlStatements.set(0);
        List<RowSpec> rows = new ArrayList<>(size);
        List<UUID> opIds = new ArrayList<>(size);
        List<UUID> pieceIds = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            RowSpec r = rowSpec("PENDING", "VENDOR", false, "IN_PRODUCTION", "ACTIVE");
            rows.add(r);
            opIds.add(r.opId);
            pieceIds.add(r.pieceId);
        }
        stubLockByIds(rows);
        stubUpdatesReturning(size);
        org.mockito.Mockito.doAnswer(inv -> {
            sqlStatements.incrementAndGet();
            return pieceIds;
        }).when(progressionPort).findPiecesWithUnresolvedOperations(any(), any());

        service.execute(new BypassCommand(opIds, null, null, VALID_REASON), pmActor);
        return sqlStatements.get();
    }

    @SuppressWarnings("unchecked")
    private void stubLockByIds(List<RowSpec> rows) {
        stubLockByIdsWithVendorGuard(rows, List.of());
    }

    @SuppressWarnings("unchecked")
    private void stubLockByIdsWithVendorGuard(List<RowSpec> rows, List<String> guardViolations) {
        java.util.concurrent.atomic.AtomicInteger call = new java.util.concurrent.atomic.AtomicInteger(0);
        when(jdbcTemplate.query(any(PreparedStatementCreator.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    sqlStatements.incrementAndGet();
                    return call.getAndIncrement() == 0
                            ? rows.stream().map(RowSpec::toLockResult).toList()
                            : guardViolations;
                });
    }

    @SuppressWarnings("unchecked")
    private void stubLockByProductStep(List<RowSpec> rows) {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(), any()))
                .thenAnswer(inv -> {
                    sqlStatements.incrementAndGet();
                    return rows.stream().map(RowSpec::toLockResult).toList();
                });
    }

    private void stubUpdatesReturning(int count) {
        when(jdbcTemplate.update(any(PreparedStatementCreator.class))).thenAnswer(inv -> {
            sqlStatements.incrementAndGet();
            return count;
        });
    }

    private static RowSpec rowSpec(
            String opStatus, String opKind, boolean extra, String pieceStatus, String scStatus) {
        return rowSpecForProduct(
                UUID.randomUUID(), UUID.randomUUID(), opStatus, opKind, extra, pieceStatus, scStatus);
    }

    private static RowSpec rowSpecForProduct(
            UUID scProductId, UUID stepId, String opStatus, String opKind, boolean extra,
            String pieceStatus, String scStatus) {
        return new RowSpec(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), stepId, scProductId,
                1, opStatus, opKind, extra, pieceStatus, scStatus);
    }

    private record RowSpec(
            UUID opId, UUID scId, UUID pieceId, UUID stepId, UUID scProductId,
            int attemptNo, String opStatus, String opKind, boolean extra,
            String pieceStatus, String scStatus) {

        Object toLockResult() {
            try {
                // Use Reflection to instantiate private LockedOperationRow via mapRow or direct ResultSet mock
                ResultSet rs = mock(ResultSet.class);
                when(rs.getObject("piece_operation_id", UUID.class)).thenReturn(opId);
                when(rs.getObject("sc_id", UUID.class)).thenReturn(scId);
                when(rs.getObject("piece_id", UUID.class)).thenReturn(pieceId);
                when(rs.getObject("snapshot_step_id", UUID.class)).thenReturn(stepId);
                when(rs.getObject("sc_product_id", UUID.class)).thenReturn(scProductId);
                when(rs.getString("piece_operation_id")).thenReturn(opId.toString());
                when(rs.getString("sc_id")).thenReturn(scId.toString());
                when(rs.getString("piece_id")).thenReturn(pieceId.toString());
                when(rs.getString("snapshot_step_id")).thenReturn(stepId.toString());
                when(rs.getString("sc_product_id")).thenReturn(scProductId.toString());
                when(rs.getInt("attempt_no")).thenReturn(attemptNo);
                when(rs.getString("op_status")).thenReturn(opStatus);
                when(rs.getString("piece_status")).thenReturn(pieceStatus);
                when(rs.getString("sc_status")).thenReturn(scStatus);
                when(rs.getInt("step_order")).thenReturn(10);
                when(rs.getBoolean("is_extra_process")).thenReturn(extra);
                when(rs.getString("operation_kind")).thenReturn(opKind);
                when(rs.getBoolean("has_later_active_or_resolved")).thenReturn(false);

                var method = JdbcOperationControlRepository.class.getDeclaredMethod("mapLockedRow", ResultSet.class);
                method.setAccessible(true);
                return method.invoke(null, rs);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }
}
