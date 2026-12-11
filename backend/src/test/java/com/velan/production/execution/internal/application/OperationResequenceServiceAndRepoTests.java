package com.velan.production.execution.internal.application;

import com.velan.production.execution.internal.domain.operationcontrol.OperationControlResult;
import com.velan.production.execution.internal.domain.operationcontrol.OperationControlType;
import com.velan.production.execution.internal.domain.operationcontrol.ResequenceCommand;
import com.velan.production.execution.internal.infrastructure.JdbcOperationControlRepository;
import com.velan.production.quality.api.PieceOperationProgressionPort;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OperationResequenceServiceAndRepoTests {

    private static final Instant NOW = Instant.parse("2026-12-11T11:30:00Z");
    private static final String VALID_REASON = "Reorder unstarted steps to match fixture";

    private JdbcTemplate jdbcTemplate;
    private AuditService auditService;
    private OperationResequenceService service;
    private AuthenticatedUser pmActor;
    private AtomicInteger sqlCount;
    private UUID prodId;
    private UUID s1;
    private UUID s2;
    private UUID s3;

    @BeforeEach
    void setUp() {
        jdbcTemplate = mock(JdbcTemplate.class);
        PieceOperationProgressionPort progressionPort = mock(PieceOperationProgressionPort.class);
        auditService = mock(AuditService.class);
        PermissionService permissionService = mock(PermissionService.class);
        sqlCount = new AtomicInteger(0);
        prodId = UUID.randomUUID();
        s1 = UUID.randomUUID();
        s2 = UUID.randomUUID();
        s3 = UUID.randomUUID();

        when(permissionService.has(OperationResequenceService.PERMISSION_OPERATION_CONTROL)).thenReturn(true);
        pmActor = new AuthenticatedUser(UUID.randomUUID(), "pm@velan.local", List.of("PM"), false);

        JdbcOperationControlRepository repo = new JdbcOperationControlRepository(
                jdbcTemplate, progressionPort, new ObjectMapper());
        service = new OperationResequenceService(
                repo, auditService, permissionService, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void resequenceValidReorderUpdatesChangedSteps() {
        stubProductHeader("ACTIVE");
        stubAllSteps(List.of(stepRow(s1, 1, null, false), stepRow(s2, 2, null, false), stepRow(s3, 3, null, false)));
        stubNonPendingCheck(List.of());
        stubUpdateAndEvents(List.of(UUID.randomUUID(), UUID.randomUUID()));

        OperationControlResult res = service.execute(
                new ResequenceCommand(prodId, List.of(s1, s3, s2), VALID_REASON), pmActor);

        assertEquals(OperationControlType.RESEQUENCE, res.controlType());
        assertEquals(2, res.affectedPieceIds().size());
        verify(auditService).recordBatch(any(), any(), any());
    }

    @Test
    void resequenceScopedAndExtraStepsFollowAnchor() {
        UUID scoped = UUID.randomUUID();
        stubProductHeader("ACTIVE");
        stubAllSteps(List.of(
                stepRow(s1, 1, null, false),
                stepRow(s2, 2, null, false),
                stepRow(scoped, 2, UUID.randomUUID(), true)));
        stubNonPendingCheck(List.of());
        stubUpdateAndEvents(List.of(UUID.randomUUID()));

        OperationControlResult res = service.execute(
                new ResequenceCommand(prodId, List.of(s2, s1), VALID_REASON), pmActor);

        assertEquals(1, res.affectedPieceIds().size());
        verify(jdbcTemplate).update(any(PreparedStatementCreator.class));
    }

    @Test
    void resequenceWhenReadyOrInProgressOnMovedStepThrows409() {
        stubProductHeader("ACTIVE");
        stubAllSteps(List.of(stepRow(s1, 1, null, false), stepRow(s2, 2, null, false)));
        stubNonPendingCheck(List.of(UUID.randomUUID()));

        assertThrows(ConflictException.class, () ->
                service.execute(new ResequenceCommand(prodId, List.of(s2, s1), VALID_REASON), pmActor));
        verify(jdbcTemplate, never()).update(any(PreparedStatementCreator.class));
    }

    @Test
    void resequenceBadStepListThrows422() {
        stubProductHeader("ACTIVE");
        stubAllSteps(List.of(stepRow(s1, 1, null, false), stepRow(s2, 2, null, false)));

        // Missing step
        assertThrows(BusinessRuleException.class, () ->
                service.execute(new ResequenceCommand(prodId, List.of(s1), VALID_REASON), pmActor));
        // Foreign step
        assertThrows(BusinessRuleException.class, () ->
                service.execute(new ResequenceCommand(prodId, List.of(s1, UUID.randomUUID()), VALID_REASON), pmActor));
    }

    @Test
    void resequenceNoOpThrows422() {
        stubProductHeader("ACTIVE");
        stubAllSteps(List.of(stepRow(s1, 1, null, false), stepRow(s2, 2, null, false)));

        assertThrows(BusinessRuleException.class, () ->
                service.execute(new ResequenceCommand(prodId, List.of(s1, s2), VALID_REASON), pmActor));
    }

    @Test
    void resequenceMovingVendorStepWithOutstandingThrows409() {
        stubProductHeader("ACTIVE");
        stubAllSteps(List.of(stepRow(s1, 1, null, false), stepRow(s2, 2, null, false)));
        stubNonPendingAndVendorGuard(List.of(), List.of(s1));

        assertThrows(ConflictException.class, () ->
                service.execute(new ResequenceCommand(prodId, List.of(s2, s1), VALID_REASON), pmActor));
        verify(jdbcTemplate, never()).update(any(PreparedStatementCreator.class));
    }

    @Test
    void resequenceWhenScNotActiveThrows422() {
        stubProductHeader("DRAFT_INTAKE");
        assertThrows(BusinessRuleException.class, () ->
                service.execute(new ResequenceCommand(prodId, List.of(s2, s1), VALID_REASON), pmActor));
    }

    @Test
    void resequenceSqlCountIsIndependentOfPieceCount() {
        int count1 = runResequenceAndCountSql(1);
        int count150 = runResequenceAndCountSql(150);
        assertEquals(6, count1);
        assertEquals(count1, count150);
    }

    @SuppressWarnings("unchecked")
    private int runResequenceAndCountSql(int pieceCount) {
        sqlCount.set(0);
        List<UUID> pieces = java.util.stream.IntStream.range(0, pieceCount)
                .mapToObj(i -> UUID.randomUUID())
                .toList();

        org.mockito.Mockito.doAnswer(inv -> {
            sqlCount.incrementAndGet();
            return List.of(Map.of("id", prodId, "sc_id", UUID.randomUUID(), "sc_status", "ACTIVE"));
        }).when(jdbcTemplate).queryForList(anyString(), eq(prodId));

        org.mockito.Mockito.doAnswer(inv -> {
            sqlCount.incrementAndGet();
            return List.of(stepRow(s1, 1, null, false), stepRow(s2, 2, null, false));
        }).when(jdbcTemplate).query(anyString(), any(RowMapper.class), eq(prodId));

        org.mockito.Mockito.doAnswer(inv -> {
            sqlCount.incrementAndGet();
            return List.of();
        }).when(jdbcTemplate).query(any(PreparedStatementCreator.class), any(RowMapper.class));

        org.mockito.Mockito.doAnswer(inv -> {
            sqlCount.incrementAndGet();
            return 2;
        }).when(jdbcTemplate).update(any(PreparedStatementCreator.class));

        org.mockito.Mockito.doAnswer(inv -> {
            sqlCount.incrementAndGet();
            return pieces;
        }).when(jdbcTemplate).query(anyString(), any(RowMapper.class), any(), any(), any(), eq(prodId));

        service.execute(new ResequenceCommand(prodId, List.of(s2, s1), VALID_REASON), pmActor);
        return sqlCount.get();
    }

    private void stubProductHeader(String scStatus) {
        when(jdbcTemplate.queryForList(anyString(), eq(prodId)))
                .thenReturn(List.of(Map.of("id", prodId, "sc_id", UUID.randomUUID(), "sc_status", scStatus)));
    }

    @SuppressWarnings("unchecked")
    private void stubAllSteps(List<Object> steps) {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(prodId)))
                .thenReturn(steps);
    }

    @SuppressWarnings("unchecked")
    private void stubNonPendingCheck(List<UUID> nonPending) {
        stubNonPendingAndVendorGuard(nonPending, List.of());
    }

    @SuppressWarnings("unchecked")
    private void stubNonPendingAndVendorGuard(List<UUID> nonPending, List<UUID> blockedVendorSteps) {
        java.util.concurrent.atomic.AtomicInteger call = new java.util.concurrent.atomic.AtomicInteger(0);
        when(jdbcTemplate.query(any(PreparedStatementCreator.class), any(RowMapper.class)))
                .thenAnswer(inv -> call.getAndIncrement() == 0 ? nonPending : blockedVendorSteps);
    }

    @SuppressWarnings("unchecked")
    private void stubUpdateAndEvents(List<UUID> pieceIds) {
        when(jdbcTemplate.update(any(PreparedStatementCreator.class))).thenReturn(2);
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(), any(), any(), eq(prodId)))
                .thenReturn(pieceIds);
    }

    private static Object stepRow(UUID id, int stepOrder, UUID scopedPieceId, boolean extra) {
        try {
            var ctor = Class.forName(
                    "com.velan.production.execution.internal.infrastructure.JdbcOperationControlRepository$TemplateStepOrderRow")
                    .getDeclaredConstructors()[0];
            ctor.setAccessible(true);
            return ctor.newInstance(id, stepOrder, scopedPieceId, extra);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
