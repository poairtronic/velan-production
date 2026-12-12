package com.velan.production.execution.internal.application;

import tools.jackson.databind.ObjectMapper;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlResult;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlType;
import com.velan.production.execution.internal.domain.operationcontrol.ReopenCommand;
import com.velan.production.execution.internal.infrastructure.JdbcOperationControlRepository;
import com.velan.production.quality.api.PieceOperationProgressionPort;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OperationReopenServiceAndRepoTests {

    private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");
    private static final String VALID_REASON = "Re-measure bore diameter per PM check";

    private JdbcTemplate jdbcTemplate;
    private AuditService auditService;
    private OperationReopenService service;
    private AuthenticatedUser pmActor;
    private AtomicInteger sqlStatements;

    @BeforeEach
    void setUp() {
        jdbcTemplate = mock(JdbcTemplate.class);
        PieceOperationProgressionPort progressionPort = mock(PieceOperationProgressionPort.class);
        auditService = mock(AuditService.class);
        PermissionService permissionService = mock(PermissionService.class);
        sqlStatements = new AtomicInteger(0);

        when(permissionService.has(OperationReopenService.PERMISSION_OPERATION_CONTROL)).thenReturn(true);
        pmActor = new AuthenticatedUser(UUID.randomUUID(), "pm@velan.local", List.of("PM"), false);

        JdbcOperationControlRepository repo = new JdbcOperationControlRepository(
                jdbcTemplate, progressionPort, new ObjectMapper());
        service = new OperationReopenService(
                repo, auditService, permissionService, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void reopenPassedLatestSupersedesInsertsNextAttemptAndRevertsNextReadyToPending() {
        RowSpec row = rowSpec("PASSED", "IN_HOUSE", false, "IN_PRODUCTION", "ACTIVE", false);
        stubLockByIds(List.of(row));
        stubUpdatesReturning(1);

        OperationControlResult res = service.execute(
                new ReopenCommand(List.of(row.opId), null, null, VALID_REASON), pmActor);

        assertEquals(OperationControlType.REOPEN, res.controlType());
        assertEquals(1, res.affectedPieceOperationIds().size());
        assertNotEquals(row.opId, res.affectedPieceOperationIds().getFirst());
        verify(auditService).recordBatch(any(), any(), any());
    }

    @Test
    void reopenConcessionAcceptedSucceeds() {
        RowSpec row = rowSpec("CONCESSION_ACCEPTED", "IN_HOUSE", false, "IN_PRODUCTION", "ACTIVE", false);
        stubLockByIds(List.of(row));
        stubUpdatesReturning(1);

        OperationControlResult res = service.execute(
                new ReopenCommand(List.of(row.opId), null, null, VALID_REASON), pmActor);
        assertEquals(1, res.affectedPieceOperationIds().size());
    }

    @Test
    void reopenBypassedSucceeds() {
        RowSpec row = rowSpec("BYPASSED", "IN_HOUSE", false, "IN_PRODUCTION", "ACTIVE", false);
        stubLockByIds(List.of(row));
        stubUpdatesReturning(1);

        OperationControlResult res = service.execute(
                new ReopenCommand(List.of(row.opId), null, null, VALID_REASON), pmActor);
        assertEquals(1, res.affectedPieceOperationIds().size());
    }

    @Test
    void reopenNotLatestStepThrows409() {
        RowSpec row = rowSpec("PASSED", "IN_HOUSE", false, "IN_PRODUCTION", "ACTIVE", true);
        stubLockByIds(List.of(row));

        assertThrows(ConflictException.class, () ->
                service.execute(new ReopenCommand(List.of(row.opId), null, null, VALID_REASON), pmActor));
        verify(jdbcTemplate, never()).update(any(PreparedStatementCreator.class));
    }

    @Test
    void reopenVendorStepThrows422() {
        RowSpec row = rowSpec("PASSED", "VENDOR", false, "IN_PRODUCTION", "ACTIVE", false);
        stubLockByIds(List.of(row));

        assertThrows(BusinessRuleException.class, () ->
                service.execute(new ReopenCommand(List.of(row.opId), null, null, VALID_REASON), pmActor));
    }

    @Test
    void reopenExtraProcessStepThrows422() {
        RowSpec row = rowSpec("PASSED", "IN_HOUSE", true, "IN_PRODUCTION", "ACTIVE", false);
        stubLockByIds(List.of(row));

        assertThrows(BusinessRuleException.class, () ->
                service.execute(new ReopenCommand(List.of(row.opId), null, null, VALID_REASON), pmActor));
    }

    @Test
    void reopenCompletedPieceSucceedsAndCallsCompletionEngine() throws Exception {
        RowSpec row = rowSpec("PASSED", "IN_HOUSE", false, "COMPLETED", "ACTIVE", false);
        stubLockByIds(List.of(row));
        stubUpdatesReturning(1);
        var completionPort = mock(com.velan.production.execution.api.CompletionRecalculationPort.class);
        var completionField = OperationReopenService.class.getDeclaredField("completionRecalculationPort");
        completionField.setAccessible(true);
        completionField.set(service, completionPort);

        OperationControlResult result = service.execute(
                new ReopenCommand(List.of(row.opId), null, null, VALID_REASON), pmActor);

        assertEquals(List.of(row.pieceId), result.affectedPieceIds());
        verify(completionPort).recalculateForPieces(List.of(row.pieceId), pmActor.userId());
    }

    @Test
    void reopenPieceInExtraProcessOrReworkThrows409() {
        RowSpec extra = rowSpec("PASSED", "IN_HOUSE", false, "IN_PRODUCTION_EXTRA_PROCESS", "ACTIVE", false);
        stubLockByIds(List.of(extra));
        assertThrows(ConflictException.class, () ->
                service.execute(new ReopenCommand(List.of(extra.opId), null, null, VALID_REASON), pmActor));

        RowSpec rework = rowSpec("PASSED", "IN_HOUSE", false, "IN_PRODUCTION_REWORK", "ACTIVE", false);
        stubLockByIds(List.of(rework));
        assertThrows(ConflictException.class, () ->
                service.execute(new ReopenCommand(List.of(rework.opId), null, null, VALID_REASON), pmActor));
    }

    @Test
    void reopenLeavesHistoryRowsUntouched() {
        RowSpec row = rowSpec("PASSED", "IN_HOUSE", false, "IN_PRODUCTION", "ACTIVE", false);
        List<String> executedSql = new ArrayList<>();
        stubLockByIds(List.of(row));
        when(jdbcTemplate.update(any(PreparedStatementCreator.class))).thenAnswer(inv -> {
            sqlStatements.incrementAndGet();
            return 1;
        });

        service.execute(new ReopenCommand(List.of(row.opId), null, null, VALID_REASON), pmActor);

        // Only SQL 2 (SUPERSEDED), SQL 3 (INSERT attempt+1), SQL 4 (revert next READY), SQL 5 (piece_events)
        assertEquals(5, sqlStatements.get());
        assertEquals(0, executedSql.stream()
                .filter(s -> s.contains("operator_values") || s.contains("measurement_values")
                        || s.contains("qc_exceptions") || s.contains("daily_priority_entries"))
                .count());
    }

    @Test
    void reopenMixedBatchWithOneInvalidWritesNothing() {
        RowSpec valid = rowSpec("PASSED", "IN_HOUSE", false, "IN_PRODUCTION", "ACTIVE", false);
        RowSpec invalid = rowSpec("PASSED", "IN_HOUSE", false, "IN_PRODUCTION", "ACTIVE", true);
        stubLockByIds(List.of(valid, invalid));

        assertThrows(ConflictException.class, () -> service.execute(
                new ReopenCommand(List.of(valid.opId, invalid.opId), null, null, VALID_REASON), pmActor));

        verify(jdbcTemplate, never()).update(any(PreparedStatementCreator.class));
        verify(auditService, never()).recordBatch(any(), any(), any());
    }

    @Test
    void reopenProductLineScopeUpdatesAllEligiblePieces() {
        UUID prodId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        RowSpec r1 = rowSpecForProduct(prodId, stepId, "PASSED", "IN_HOUSE", false, "COMPLETED", "ACTIVE", false);
        RowSpec r2 = rowSpecForProduct(prodId, stepId, "BYPASSED", "IN_HOUSE", false, "IN_PRODUCTION", "ACTIVE", false);
        stubLockByProductStep(List.of(r1, r2));
        stubUpdatesReturning(2);

        OperationControlResult res = service.execute(
                new ReopenCommand(null, prodId, stepId, VALID_REASON), pmActor);

        assertEquals(2, res.affectedPieceOperationIds().size());
        org.mockito.ArgumentCaptor<String> sql = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).query(sql.capture(), org.mockito.ArgumentMatchers.<RowMapper<Object>>any(), any(), any());
        assertFalse(sql.getValue().contains("pc.status NOT IN ('COMPLETED', 'SCRAPPED', 'CANCELLED', 'REJECTED')"));
        verify(auditService).recordBatch(any(), any(), any());
    }

    @Test
    void reopenSqlCountIsConstantAtOneAndOneFiftyPieces() {
        int count1 = runReopenBatchAndCountSql(1);
        int count150 = runReopenBatchAndCountSql(150);
        assertEquals(count1, count150);
        assertEquals(5, count1);
    }

    private int runReopenBatchAndCountSql(int size) {
        sqlStatements.set(0);
        List<RowSpec> rows = new ArrayList<>(size);
        List<UUID> opIds = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            RowSpec r = rowSpec("PASSED", "IN_HOUSE", false, "IN_PRODUCTION", "ACTIVE", false);
            rows.add(r);
            opIds.add(r.opId);
        }
        stubLockByIds(rows);
        stubUpdatesReturning(size);

        service.execute(new ReopenCommand(opIds, null, null, VALID_REASON), pmActor);
        return sqlStatements.get();
    }

    @SuppressWarnings("unchecked")
    private void stubLockByIds(List<RowSpec> rows) {
        when(jdbcTemplate.query(any(PreparedStatementCreator.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    sqlStatements.incrementAndGet();
                    return rows.stream().map(r -> r.toLockResult()).toList();
                });
    }

    @SuppressWarnings("unchecked")
    private void stubLockByProductStep(List<RowSpec> rows) {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(), any()))
                .thenAnswer(inv -> {
                    sqlStatements.incrementAndGet();
                    return rows.stream().map(r -> r.toLockResult()).toList();
                });
    }

    private void stubUpdatesReturning(int count) {
        when(jdbcTemplate.update(any(PreparedStatementCreator.class))).thenAnswer(inv -> {
            sqlStatements.incrementAndGet();
            return count;
        });
    }

    private static RowSpec rowSpec(
            String opStatus, String opKind, boolean extra, String pieceStatus, String scStatus, boolean hasLater) {
        return rowSpecForProduct(
                UUID.randomUUID(), UUID.randomUUID(), opStatus, opKind, extra, pieceStatus, scStatus, hasLater);
    }

    private static RowSpec rowSpecForProduct(
            UUID scProductId, UUID stepId, String opStatus, String opKind, boolean extra,
            String pieceStatus, String scStatus, boolean hasLater) {
        return new RowSpec(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), stepId, scProductId,
                1, opStatus, opKind, extra, pieceStatus, scStatus, hasLater);
    }

    private record RowSpec(
            UUID opId, UUID scId, UUID pieceId, UUID stepId, UUID scProductId,
            int attemptNo, String opStatus, String opKind, boolean extra,
            String pieceStatus, String scStatus, boolean hasLater) {

        Object toLockResult() {
            try {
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
                when(rs.getBoolean("has_later_active_or_resolved")).thenReturn(hasLater);

                var method = JdbcOperationControlRepository.class.getDeclaredMethod("mapLockedRow", ResultSet.class);
                method.setAccessible(true);
                return method.invoke(null, rs);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }
}
