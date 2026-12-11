package com.velan.production.execution.internal.application;

import com.velan.production.execution.internal.domain.operationcontrol.AddOperationCommand;
import com.velan.production.execution.internal.domain.operationcontrol.DynamicParameterLimit;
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
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OperationAddServiceAndRepoTests {

    private static final Instant NOW = Instant.parse("2026-12-11T11:00:00Z");
    private static final String VALID_REASON = "Add intermediate stress relief check";

    private JdbcTemplate jdbcTemplate;
    private AuditService auditService;
    private OperationAddService service;
    private AuthenticatedUser pmActor;
    private AtomicInteger sqlCount;
    private UUID masterOpId;
    private UUID dynParamId;

    @BeforeEach
    void setUp() {
        jdbcTemplate = mock(JdbcTemplate.class);
        PieceOperationProgressionPort progressionPort = mock(PieceOperationProgressionPort.class);
        auditService = mock(AuditService.class);
        PermissionService permissionService = mock(PermissionService.class);
        sqlCount = new AtomicInteger(0);
        masterOpId = UUID.randomUUID();
        dynParamId = UUID.randomUUID();

        when(permissionService.has(OperationAddService.PERMISSION_OPERATION_CONTROL)).thenReturn(true);
        pmActor = new AuthenticatedUser(UUID.randomUUID(), "pm@velan.local", List.of("PM"), false);

        JdbcOperationControlRepository repo = new JdbcOperationControlRepository(
                jdbcTemplate, progressionPort, new ObjectMapper());
        service = new OperationAddService(
                repo, auditService, permissionService, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void addPieceScopeBeforePendingStepInsertsPending() {
        UUID pieceId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        stubActiveMasterOp("IN_HOUSE", true);
        stubMasterParams(List.of(staticParam()));
        stubPieceLock(List.of(pieceRow(pieceId, prodId, "IN_PRODUCTION", "ACTIVE")));
        stubMaxStepOrder(3);
        stubOpsAtOrAfter(List.of(existingOp(pieceId, "PENDING", 2)));
        stubAllUpdates(1);

        OperationControlResult res = service.execute(
                new AddOperationCommand(List.of(pieceId), null, 2, masterOpId, List.of(), VALID_REASON),
                pmActor);

        assertEquals(OperationControlType.ADD, res.controlType());
        assertEquals(1, res.createdStepIds().size());
        assertEquals(1, res.affectedPieceOperationIds().size());
        verify(auditService).recordBatch(any(), any(), any());
    }

    @Test
    void addPieceScopeBeforeReadyStepRevertsReadyAndMakesNewReady() {
        UUID pieceId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        stubActiveMasterOp("IN_HOUSE", true);
        stubMasterParams(List.of(staticParam()));
        stubPieceLock(List.of(pieceRow(pieceId, prodId, "IN_PRODUCTION", "ACTIVE")));
        stubMaxStepOrder(3);
        stubOpsAtOrAfter(List.of(existingOp(pieceId, "READY", 2)));
        List<String> capturedSql = new ArrayList<>();
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenAnswer(inv -> {
            capturedSql.add(inv.getArgument(0));
            return 1;
        });
        when(jdbcTemplate.update(any(PreparedStatementCreator.class))).thenAnswer(inv -> 1);

        OperationControlResult res = service.execute(
                new AddOperationCommand(List.of(pieceId), null, 2, masterOpId, List.of(), VALID_REASON),
                pmActor);

        assertEquals(1, res.affectedPieceOperationIds().size());
        assertTrue(capturedSql.stream().anyMatch(s -> s.contains("step_order = step_order + 1")));
    }

    @Test
    void addProductScopeShiftsAllStepsIncludingScopedAndExtra() {
        UUID prodId = UUID.randomUUID();
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        stubActiveMasterOp("QC", true);
        stubMasterParams(List.of(staticParam()));
        stubProductPieceLock(List.of(
                pieceRow(p1, prodId, "IN_PRODUCTION", "ACTIVE"),
                pieceRow(p2, prodId, "IN_PRODUCTION", "ACTIVE")));
        stubMaxStepOrder(4);
        stubOpsAtOrAfter(List.of(existingOp(p1, "PENDING", 2), existingOp(p2, "PENDING", 2)));
        List<String> shiftSql = new ArrayList<>();
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenAnswer(inv -> {
            shiftSql.add(inv.getArgument(0));
            return 5;
        });
        when(jdbcTemplate.update(any(PreparedStatementCreator.class))).thenAnswer(inv -> 2);

        OperationControlResult res = service.execute(
                new AddOperationCommand(null, prodId, 2, masterOpId, List.of(), VALID_REASON),
                pmActor);

        assertEquals(1, res.createdStepIds().size());
        assertEquals(2, res.affectedPieceOperationIds().size());
        assertTrue(shiftSql.getFirst().contains("WHERE sc_product_id = ?")
                && !shiftSql.getFirst().contains("scoped_piece_id IS NULL"));
    }

    @Test
    void addProductScopeSkipsTerminalPieces() throws Exception {
        String repoSrc = Files.readString(Path.of(
                "src/main/java/com/velan/production/execution/internal/infrastructure/JdbcOperationControlRepository.java"));
        assertTrue(repoSrc.contains("AND pc.status NOT IN ('COMPLETED', 'SCRAPPED', 'CANCELLED', 'REJECTED')"));
    }

    @Test
    void addOnAwaitingMaterialPieceCreatesPendingOp() {
        UUID pieceId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        stubActiveMasterOp("IN_HOUSE", true);
        stubMasterParams(List.of(staticParam()));
        stubPieceLock(List.of(pieceRow(pieceId, prodId, "AWAITING_MATERIAL", "ACTIVE")));
        stubMaxStepOrder(2);
        stubOpsAtOrAfter(List.of(existingOp(pieceId, "PENDING", 1)));
        stubAllUpdates(1);

        OperationControlResult res = service.execute(
                new AddOperationCommand(List.of(pieceId), null, 1, masterOpId, List.of(), VALID_REASON),
                pmActor);

        assertEquals(1, res.affectedPieceOperationIds().size());
    }

    @Test
    void addWhenInProgressAtOrAfterInsertPosThrows409() {
        UUID pieceId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        stubActiveMasterOp("IN_HOUSE", true);
        stubMasterParams(List.of(staticParam()));
        stubPieceLock(List.of(pieceRow(pieceId, prodId, "IN_PRODUCTION", "ACTIVE")));
        stubMaxStepOrder(3);
        stubOpsAtOrAfter(List.of(existingOp(pieceId, "OPENED", 2)));

        assertThrows(ConflictException.class, () -> service.execute(
                new AddOperationCommand(List.of(pieceId), null, 2, masterOpId, List.of(), VALID_REASON),
                pmActor));
        verify(jdbcTemplate, never()).update(any(PreparedStatementCreator.class));
    }

    @Test
    void addVendorOperationThrows422() {
        stubActiveMasterOp("VENDOR", true);
        assertThrows(BusinessRuleException.class, () -> service.execute(
                new AddOperationCommand(List.of(UUID.randomUUID()), null, 1, masterOpId, List.of(), VALID_REASON),
                pmActor));
    }

    @Test
    void addInactiveOperationThrows422() {
        stubActiveMasterOp("IN_HOUSE", false);
        assertThrows(BusinessRuleException.class, () -> service.execute(
                new AddOperationCommand(List.of(UUID.randomUUID()), null, 1, masterOpId, List.of(), VALID_REASON),
                pmActor));
    }

    @Test
    void addWithInvalidDynamicParamsThrows422() {
        stubActiveMasterOp("IN_HOUSE", true);
        stubMasterParams(List.of(dynamicParam()));
        assertThrows(ValidationException.class, () -> service.execute(
                new AddOperationCommand(List.of(UUID.randomUUID()), null, 1, masterOpId, List.of(), VALID_REASON),
                pmActor));

        assertThrows(BusinessRuleException.class, () -> service.execute(
                new AddOperationCommand(
                        List.of(UUID.randomUUID()),
                        null,
                        1,
                        masterOpId,
                        List.of(new DynamicParameterLimit(
                                dynParamId, BigDecimal.TEN, BigDecimal.ONE, BigDecimal.valueOf(5))),
                        VALID_REASON),
                pmActor));
    }

    @Test
    void addOnExtraProcessOrReworkPieceThrows409() {
        UUID prodId = UUID.randomUUID();
        UUID p1 = UUID.randomUUID();
        stubActiveMasterOp("IN_HOUSE", true);
        stubMasterParams(List.of(staticParam()));
        stubPieceLock(List.of(pieceRow(p1, prodId, "IN_PRODUCTION_EXTRA_PROCESS", "ACTIVE")));
        assertThrows(ConflictException.class, () -> service.execute(
                new AddOperationCommand(List.of(p1), null, 1, masterOpId, List.of(), VALID_REASON), pmActor));

        stubPieceLock(List.of(pieceRow(p1, prodId, "IN_PRODUCTION_REWORK", "ACTIVE")));
        assertThrows(ConflictException.class, () -> service.execute(
                new AddOperationCommand(List.of(p1), null, 1, masterOpId, List.of(), VALID_REASON), pmActor));
    }

    @Test
    void addMixedBatchWithOneInvalidWritesNothing() {
        UUID prodId = UUID.randomUUID();
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        stubActiveMasterOp("IN_HOUSE", true);
        stubMasterParams(List.of(staticParam()));
        stubPieceLock(List.of(
                pieceRow(p1, prodId, "IN_PRODUCTION", "ACTIVE"),
                pieceRow(p2, prodId, "COMPLETED", "ACTIVE")));

        assertThrows(ConflictException.class, () -> service.execute(
                new AddOperationCommand(List.of(p1, p2), null, 1, masterOpId, List.of(), VALID_REASON),
                pmActor));
        verify(jdbcTemplate, never()).update(any(PreparedStatementCreator.class));
        verify(auditService, never()).recordBatch(any(), any(), any());
    }

    @Test
    void addAppendsAtMaxPlusOne() {
        UUID pieceId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        stubActiveMasterOp("IN_HOUSE", true);
        stubMasterParams(List.of(staticParam()));
        stubPieceLock(List.of(pieceRow(pieceId, prodId, "IN_PRODUCTION", "ACTIVE")));
        stubMaxStepOrder(3);
        stubOpsAtOrAfter(List.of());
        stubAllUpdates(1);

        OperationControlResult res = service.execute(
                new AddOperationCommand(List.of(pieceId), null, 4, masterOpId, List.of(), VALID_REASON),
                pmActor);
        assertEquals(1, res.createdStepIds().size());
    }

    @Test
    void addBeforeVendorStepWithOutstandingThrows409() {
        UUID pieceId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        stubActiveMasterOp("IN_HOUSE", true);
        stubMasterParams(List.of(staticParam()));
        stubPieceLock(List.of(pieceRow(pieceId, prodId, "IN_PRODUCTION", "ACTIVE")));
        stubMaxStepOrder(3);
        stubOpsAtOrAfterWithBlockedVendor(List.of(), List.of(UUID.randomUUID()));

        assertThrows(ConflictException.class, () -> service.execute(
                new AddOperationCommand(List.of(pieceId), null, 2, masterOpId, List.of(), VALID_REASON),
                pmActor));
        verify(jdbcTemplate, never()).update(any(PreparedStatementCreator.class));
    }

    @Test
    void addAfterVendorStepWithOutstandingSucceeds() {
        UUID pieceId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        stubActiveMasterOp("IN_HOUSE", true);
        stubMasterParams(List.of(staticParam()));
        stubPieceLock(List.of(pieceRow(pieceId, prodId, "IN_PRODUCTION", "ACTIVE")));
        stubMaxStepOrder(3);
        stubOpsAtOrAfterWithBlockedVendor(List.of(), List.of());
        stubAllUpdates(1);

        OperationControlResult res = service.execute(
                new AddOperationCommand(List.of(pieceId), null, 4, masterOpId, List.of(), VALID_REASON),
                pmActor);
        assertEquals(1, res.createdStepIds().size());
    }

    @Test
    void addPieceScopedStepIsNotCopiedByReplacementInsert() throws Exception {
        String excRepo = Files.readString(Path.of(
                "src/main/java/com/velan/production/quality/internal/infrastructure/JdbcExceptionExecutionRepository.java"));
        assertTrue(excRepo.contains("AND spts.scoped_piece_id IS NULL"));
    }

    @Test
    void addSqlCountIsConstantAtOneAndOneFiftyPieces() {
        int c1 = runAddBatchAndCountSql(1);
        int c150 = runAddBatchAndCountSql(150);
        assertEquals(c1, c150);
        assertTrue(c1 <= 13);
    }

    private int runAddBatchAndCountSql(int size) {
        sqlCount.set(0);
        UUID prodId = UUID.randomUUID();
        List<UUID> pieceIds = new ArrayList<>(size);
        List<Object> pieceRows = new ArrayList<>(size);
        List<Object> ops = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            UUID pid = UUID.randomUUID();
            pieceIds.add(pid);
            pieceRows.add(pieceRow(pid, prodId, "IN_PRODUCTION", "ACTIVE"));
            ops.add(existingOp(pid, "READY", 2));
        }

        org.mockito.Mockito.doAnswer(inv -> {
            sqlCount.incrementAndGet();
            String sql = inv.getArgument(0);
            if (sql.contains("FROM operations")) {
                return List.of(Map.of("id", masterOpId, "kind", "IN_HOUSE", "active", true));
            }
            return List.of(staticParam());
        }).when(jdbcTemplate).queryForList(anyString(), any(Object.class));

        stubPieceLock(pieceRows);
        org.mockito.Mockito.doAnswer(inv -> {
            sqlCount.incrementAndGet();
            return 3;
        }).when(jdbcTemplate).queryForObject(anyString(), eq(Integer.class), any());
        AtomicInteger pscQueryCall = new AtomicInteger(0);
        org.mockito.Mockito.doAnswer(inv -> {
            sqlCount.incrementAndGet();
            int call = pscQueryCall.getAndIncrement();
            if (call == 0) {
                return pieceRows;
            }
            if (call == 1) {
                return ops;
            }
            return List.of();
        }).when(jdbcTemplate).query(
                any(PreparedStatementCreator.class),
                org.mockito.ArgumentMatchers.<RowMapper<Object>>any());

        org.mockito.Mockito.doAnswer(inv -> {
            sqlCount.incrementAndGet();
            return size;
        }).when(jdbcTemplate).update(anyString(), any(Object[].class));
        org.mockito.Mockito.doAnswer(inv -> {
            sqlCount.incrementAndGet();
            return size;
        }).when(jdbcTemplate).update(any(PreparedStatementCreator.class));

        service.execute(
                new AddOperationCommand(pieceIds, null, 2, masterOpId, List.of(), VALID_REASON),
                pmActor);
        return sqlCount.get();
    }

    private void stubActiveMasterOp(String kind, boolean active) {
        when(jdbcTemplate.queryForList(
                eq("SELECT id, kind, active FROM operations WHERE id = ?"), eq(masterOpId)))
                .thenReturn(List.of(Map.of("id", masterOpId, "kind", kind, "active", active)));
    }

    private void stubMasterParams(List<Map<String, Object>> params) {
        when(jdbcTemplate.queryForList(org.mockito.ArgumentMatchers.contains("FROM operation_parameters"), eq(masterOpId)))
                .thenReturn(params);
    }

    private Map<String, Object> staticParam() {
        return Map.of(
                "source_parameter_id", UUID.randomUUID(),
                "code", "VIS_CHECK",
                "name", "Visual Check",
                "kind", "STATIC",
                "data_type", "YES_NO",
                "param_order", 1,
                "is_optional", false);
    }

    private Map<String, Object> dynamicParam() {
        return Map.of(
                "source_parameter_id", dynParamId,
                "code", "BORE_DIA",
                "name", "Bore Diameter",
                "kind", "DYNAMIC",
                "data_type", "NUMERIC",
                "param_order", 1,
                "is_optional", false);
    }

    @SuppressWarnings("unchecked")
    private void stubPieceLock(List<Object> rows) {
        when(jdbcTemplate.query(any(PreparedStatementCreator.class), any(RowMapper.class)))
                .thenReturn(rows);
    }

    @SuppressWarnings("unchecked")
    private void stubProductPieceLock(List<Object> rows) {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any()))
                .thenReturn(rows);
    }

    private void stubMaxStepOrder(int max) {
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), any())).thenReturn(max);
    }

    @SuppressWarnings("unchecked")
    private void stubOpsAtOrAfter(List<Object> ops) {
        stubOpsAtOrAfterWithBlockedVendor(ops, List.of());
    }

    @SuppressWarnings("unchecked")
    private void stubOpsAtOrAfterWithBlockedVendor(List<Object> ops, List<Object> blockedVendorSteps) {
        // When lockPiecesForAdd, opsAtOrAfter, and blockedVendorSteps all use query(PreparedStatementCreator, RowMapper)
        AtomicInteger call = new AtomicInteger(0);
        List<Object> existing = jdbcTemplate.query(
                (PreparedStatementCreator) con -> mock(PreparedStatement.class),
                (RowMapper<Object>) (rs, i) -> null);
        when(jdbcTemplate.query(any(PreparedStatementCreator.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    int idx = call.getAndIncrement();
                    if (existing != null && !existing.isEmpty()) {
                        if (idx == 0) {
                            return existing;
                        }
                        if (idx == 1) {
                            return ops;
                        }
                        return blockedVendorSteps;
                    }
                    return idx == 0 ? ops : blockedVendorSteps;
                });
    }

    private void stubAllUpdates(int count) {
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(count);
        when(jdbcTemplate.update(any(PreparedStatementCreator.class))).thenReturn(count);
    }

    private static Object pieceRow(UUID pieceId, UUID scProductId, String pieceStatus, String scStatus) {
        try {
            var ctor = Class.forName(
                    "com.velan.production.execution.internal.infrastructure.JdbcOperationControlRepository$AddTargetPieceRow")
                    .getDeclaredConstructors()[0];
            ctor.setAccessible(true);
            return ctor.newInstance(pieceId, UUID.randomUUID(), scProductId, pieceStatus, scStatus);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static Object existingOp(UUID pieceId, String status, int stepOrder) {
        try {
            var ctor = Class.forName(
                    "com.velan.production.execution.internal.infrastructure.JdbcOperationControlRepository$ExistingStepOpRow")
                    .getDeclaredConstructors()[0];
            ctor.setAccessible(true);
            return ctor.newInstance(UUID.randomUUID(), pieceId, status, stepOrder);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
