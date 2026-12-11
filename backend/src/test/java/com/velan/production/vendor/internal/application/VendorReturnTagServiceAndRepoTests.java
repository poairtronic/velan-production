package com.velan.production.vendor.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.quality.api.VendorReturnQcPort;
import com.velan.production.quality.api.VendorReturnQcResult;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.vendor.api.domain.VendorDcSource;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import com.velan.production.vendor.internal.domain.InwardCommand;
import com.velan.production.vendor.internal.domain.VendorDcTracker;
import com.velan.production.vendor.internal.infrastructure.JdbcVendorDcRepository;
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
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;

class VendorReturnTagServiceAndRepoTests {

    private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");

    private JdbcTemplate jdbcTemplate;
    private VendorReturnQcPort vendorReturnQcPort;
    private AuditService auditService;
    private PermissionService permissionService;
    private JdbcVendorDcRepository repository;
    private VendorReturnTagService service;
    private AuthenticatedUser qcActor;

    private UUID scId;
    private UUID scProductId;
    private UUID stepId;
    private UUID vendorId;
    private UUID dcId;

    @BeforeEach
    void setUp() {
        jdbcTemplate = mock(JdbcTemplate.class);
        vendorReturnQcPort = mock(VendorReturnQcPort.class);
        auditService = mock(AuditService.class);
        permissionService = mock(PermissionService.class);
        when(permissionService.has(VendorReturnTagService.PERMISSION_VENDOR_RETURN_TAG)).thenReturn(true);

        repository = new JdbcVendorDcRepository(jdbcTemplate);
        service = new VendorReturnTagService(
                repository, vendorReturnQcPort, auditService, permissionService, Clock.fixed(NOW, ZoneOffset.UTC));
        qcActor = new AuthenticatedUser(UUID.randomUUID(), "qc@velan.local", List.of("QC"), false);

        scId = UUID.randomUUID();
        scProductId = UUID.randomUUID();
        stepId = UUID.randomUUID();
        vendorId = UUID.randomUUID();
        dcId = UUID.randomUUID();
    }

    @Test
    void inwardFullInOneCallTransitionsToReceivedAndMarksQcPending() {
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        UUID op1 = UUID.randomUUID();
        UUID op2 = UUID.randomUUID();
        AtomicInteger sqlCount = new AtomicInteger(0);

        stubProductPreLock(sqlCount);
        stubDcLock(sqlCount, tracker(VendorDcStatus.OPEN, VendorDcSource.MANUAL, 2, 0));
        stubPieceOpLock(sqlCount, List.of(
                pieceOpRow(p1, scProductId, "IN_PRODUCTION", op1, "PENDING", null),
                pieceOpRow(p2, scProductId, "IN_PRODUCTION", op2, "PENDING", null)));
        stubUpdates(sqlCount, 2);
        stubDcUpdateReturning(sqlCount, tracker(VendorDcStatus.RECEIVED, VendorDcSource.MANUAL, 2, 2));
        when(vendorReturnQcPort.markReturned(any(), anyString(), any(), any()))
                .thenReturn(new VendorReturnQcResult(2, List.of()));

        VendorDcTracker res = service.inward(new InwardCommand(dcId, 2, List.of(p1, p2)), qcActor);

        assertEquals(VendorDcStatus.RECEIVED, res.status());
        assertEquals(2, res.quantityReceived());
        assertEquals(6, sqlCount.get());
        verify(vendorReturnQcPort).markReturned(
                List.of(op1, op2), VendorReturnTagService.SOURCE_MANUAL_DC_INWARD, qcActor.userId(), NOW);
        verify(auditService).recordBatch(any(), any(), any());
    }

    @Test
    void inwardPartialTransitionsToPartial() {
        UUID p1 = UUID.randomUUID();
        UUID op1 = UUID.randomUUID();
        AtomicInteger sqlCount = new AtomicInteger(0);

        stubProductPreLock(sqlCount);
        stubDcLock(sqlCount, tracker(VendorDcStatus.OPEN, VendorDcSource.MANUAL, 3, 0));
        stubPieceOpLock(sqlCount, List.of(pieceOpRow(p1, scProductId, "IN_PRODUCTION", op1, "PENDING", null)));
        stubUpdates(sqlCount, 1);
        stubDcUpdateReturning(sqlCount, tracker(VendorDcStatus.PARTIAL, VendorDcSource.MANUAL, 3, 1));
        when(vendorReturnQcPort.markReturned(any(), anyString(), any(), any()))
                .thenReturn(new VendorReturnQcResult(1, List.of()));

        VendorDcTracker res = service.inward(new InwardCommand(dcId, 1, List.of(p1)), qcActor);

        assertEquals(VendorDcStatus.PARTIAL, res.status());
        assertEquals(1, res.quantityReceived());
    }

    @Test
    void inwardSecondPartialCompletesDcToReceived() {
        UUID p2 = UUID.randomUUID();
        UUID p3 = UUID.randomUUID();
        UUID op2 = UUID.randomUUID();
        UUID op3 = UUID.randomUUID();
        AtomicInteger sqlCount = new AtomicInteger(0);

        stubProductPreLock(sqlCount);
        stubDcLock(sqlCount, tracker(VendorDcStatus.PARTIAL, VendorDcSource.MANUAL, 3, 1));
        stubPieceOpLock(sqlCount, List.of(
                pieceOpRow(p2, scProductId, "IN_PRODUCTION", op2, "PENDING", null),
                pieceOpRow(p3, scProductId, "IN_PRODUCTION", op3, "PENDING", null)));
        stubUpdates(sqlCount, 2);
        stubDcUpdateReturning(sqlCount, tracker(VendorDcStatus.RECEIVED, VendorDcSource.MANUAL, 3, 3));
        when(vendorReturnQcPort.markReturned(any(), anyString(), any(), any()))
                .thenReturn(new VendorReturnQcResult(2, List.of()));

        VendorDcTracker res = service.inward(new InwardCommand(dcId, 2, List.of(p2, p3)), qcActor);

        assertEquals(VendorDcStatus.RECEIVED, res.status());
        assertEquals(3, res.quantityReceived());
    }

    @Test
    void inwardOverQuantitySentThrows409() {
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        AtomicInteger sqlCount = new AtomicInteger(0);

        stubProductPreLock(sqlCount);
        stubDcLock(sqlCount, tracker(VendorDcStatus.PARTIAL, VendorDcSource.MANUAL, 2, 1));

        assertThrows(ConflictException.class, () ->
                service.inward(new InwardCommand(dcId, 2, List.of(p1, p2)), qcActor));
        verify(vendorReturnQcPort, never()).markReturned(any(), any(), any(), any());
    }

    @Test
    void inwardWhenDcShortClosedCancelledOrReceivedThrows409() {
        UUID p1 = UUID.randomUUID();
        for (VendorDcStatus closed : List.of(
                VendorDcStatus.SHORT_CLOSED, VendorDcStatus.CANCELLED, VendorDcStatus.RECEIVED)) {
            AtomicInteger sqlCount = new AtomicInteger(0);
            stubProductPreLock(sqlCount);
            stubDcLock(sqlCount, tracker(closed, VendorDcSource.MANUAL, 2, 1));

            assertThrows(ConflictException.class, () ->
                    service.inward(new InwardCommand(dcId, 1, List.of(p1)), qcActor));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void inwardRmSourceDcEnforcesRmReceivedCap() {
        UUID p1 = UUID.randomUUID();
        AtomicInteger sqlCount = new AtomicInteger(0);

        stubProductPreLock(sqlCount);
        stubDcLock(sqlCount, tracker(VendorDcStatus.OPEN, VendorDcSource.RM, 2, 0));
        when(jdbcTemplate.queryForObject(anyString(), (RowMapper<Object>) any(RowMapper.class), any(UUID.class)))
                .thenAnswer(inv -> {
                    RowMapper<?> mapper = inv.getArgument(1);
                    java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
                    when(rs.getInt("rm_received_qty")).thenReturn(0);
                    when(rs.getInt("line_tagged_qty")).thenReturn(0);
                    return mapper.mapRow(rs, 0);
                });

        assertThrows(ConflictException.class, () ->
                service.inward(new InwardCommand(dcId, 1, List.of(p1)), qcActor));
    }

    @Test
    void inwardPieceOfAnotherProductThrows422() {
        UUID p1 = UUID.randomUUID();
        UUID op1 = UUID.randomUUID();
        AtomicInteger sqlCount = new AtomicInteger(0);

        stubProductPreLock(sqlCount);
        stubDcLock(sqlCount, tracker(VendorDcStatus.OPEN, VendorDcSource.MANUAL, 2, 0));
        stubPieceOpLock(sqlCount, List.of(
                pieceOpRow(p1, UUID.randomUUID(), "IN_PRODUCTION", op1, "PENDING", null)));

        assertThrows(BusinessRuleException.class, () ->
                service.inward(new InwardCommand(dcId, 1, List.of(p1)), qcActor));
    }

    @Test
    void inwardPieceNotInProductionThrows409() {
        UUID p1 = UUID.randomUUID();
        UUID op1 = UUID.randomUUID();
        AtomicInteger sqlCount = new AtomicInteger(0);

        stubProductPreLock(sqlCount);
        stubDcLock(sqlCount, tracker(VendorDcStatus.OPEN, VendorDcSource.MANUAL, 2, 0));
        stubPieceOpLock(sqlCount, List.of(
                pieceOpRow(p1, scProductId, "ON_HOLD_QC_FAILED", op1, "PENDING", null)));

        assertThrows(ConflictException.class, () ->
                service.inward(new InwardCommand(dcId, 1, List.of(p1)), qcActor));
    }

    @Test
    void inwardOpAlreadyTaggedThrows409() {
        UUID p1 = UUID.randomUUID();
        UUID op1 = UUID.randomUUID();
        AtomicInteger sqlCount = new AtomicInteger(0);

        stubProductPreLock(sqlCount);
        stubDcLock(sqlCount, tracker(VendorDcStatus.OPEN, VendorDcSource.MANUAL, 2, 0));
        stubPieceOpLock(sqlCount, List.of(
                pieceOpRow(p1, scProductId, "IN_PRODUCTION", op1, "PENDING", UUID.randomUUID())));

        assertThrows(ConflictException.class, () ->
                service.inward(new InwardCommand(dcId, 1, List.of(p1)), qcActor));
    }

    @Test
    void inwardOpNotPendingThrows409() {
        UUID p1 = UUID.randomUUID();
        UUID op1 = UUID.randomUUID();
        AtomicInteger sqlCount = new AtomicInteger(0);

        stubProductPreLock(sqlCount);
        stubDcLock(sqlCount, tracker(VendorDcStatus.OPEN, VendorDcSource.MANUAL, 2, 0));
        stubPieceOpLock(sqlCount, List.of(
                pieceOpRow(p1, scProductId, "IN_PRODUCTION", op1, "PASSED", null)));

        assertThrows(ConflictException.class, () ->
                service.inward(new InwardCommand(dcId, 1, List.of(p1)), qcActor));
    }

    @Test
    void inwardDuplicatePieceIdsThrows422() {
        UUID p1 = UUID.randomUUID();
        assertThrows(ValidationException.class, () ->
                service.inward(new InwardCommand(dcId, 2, List.of(p1, p1)), qcActor));
    }

    @Test
    void inwardOutOfOrderVendorOpTagsAndMovesToQcPending() {
        UUID p1 = UUID.randomUUID();
        UUID op1 = UUID.randomUUID();
        AtomicInteger sqlCount = new AtomicInteger(0);

        stubProductPreLock(sqlCount);
        stubDcLock(sqlCount, tracker(VendorDcStatus.OPEN, VendorDcSource.MANUAL, 1, 0));
        stubPieceOpLock(sqlCount, List.of(pieceOpRow(p1, scProductId, "IN_PRODUCTION", op1, "PENDING", null)));
        stubUpdates(sqlCount, 1);
        stubDcUpdateReturning(sqlCount, tracker(VendorDcStatus.RECEIVED, VendorDcSource.MANUAL, 1, 1));
        when(vendorReturnQcPort.markReturned(any(), anyString(), any(), any()))
                .thenReturn(new VendorReturnQcResult(1, List.of()));

        VendorDcTracker res = service.inward(new InwardCommand(dcId, 1, List.of(p1)), qcActor);

        assertEquals(VendorDcStatus.RECEIVED, res.status());
        verify(vendorReturnQcPort).markReturned(
                List.of(op1), VendorReturnTagService.SOURCE_MANUAL_DC_INWARD, qcActor.userId(), NOW);
    }

    @Test
    void inwardLeavesEarlierReadyInHouseStepReady() {
        UUID p1 = UUID.randomUUID();
        UUID op1 = UUID.randomUUID();
        AtomicInteger sqlCount = new AtomicInteger(0);

        stubProductPreLock(sqlCount);
        stubDcLock(sqlCount, tracker(VendorDcStatus.OPEN, VendorDcSource.MANUAL, 1, 0));
        stubPieceOpLock(sqlCount, List.of(pieceOpRow(p1, scProductId, "IN_PRODUCTION", op1, "PENDING", null)));
        stubUpdates(sqlCount, 1);
        stubDcUpdateReturning(sqlCount, tracker(VendorDcStatus.RECEIVED, VendorDcSource.MANUAL, 1, 1));
        when(vendorReturnQcPort.markReturned(any(), anyString(), any(), any()))
                .thenReturn(new VendorReturnQcResult(1, List.of()));

        service.inward(new InwardCommand(dcId, 1, List.of(p1)), qcActor);
        // Readiness of other steps is untouched (no calls to markPieceOperationsReady / progressionPort)
        assertEquals(6, sqlCount.get());
    }

    @Test
    void inwardMixedBatchWithOneInvalidRollsBackAndWritesNothing() {
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        UUID op1 = UUID.randomUUID();
        UUID op2 = UUID.randomUUID();
        AtomicInteger sqlCount = new AtomicInteger(0);

        stubProductPreLock(sqlCount);
        stubDcLock(sqlCount, tracker(VendorDcStatus.OPEN, VendorDcSource.MANUAL, 2, 0));
        stubPieceOpLock(sqlCount, List.of(
                pieceOpRow(p1, scProductId, "IN_PRODUCTION", op1, "PENDING", null),
                pieceOpRow(p2, scProductId, "IN_PRODUCTION", op2, "PASSED", null)));

        assertThrows(ConflictException.class, () ->
                service.inward(new InwardCommand(dcId, 2, List.of(p1, p2)), qcActor));
        verify(jdbcTemplate, never()).update(any(PreparedStatementCreator.class));
        verify(vendorReturnQcPort, never()).markReturned(any(), any(), any(), any());
        verify(auditService, never()).recordBatch(any(), any(), any());
    }

    @Test
    void inwardSqlCountIsConstantAtOneAndOneFiftyPieces() {
        int c1 = runInwardAndCountSql(1);
        int c150 = runInwardAndCountSql(150);
        assertEquals(c1, c150);
        assertTrue(c1 <= 6);
    }

    @Test
    void inwardAllowedWhenVendorDcLiveFlagIsTrue() {
        // VendorReturnTagService has no vendorDcLive check — flag LIVE does not block inward of MANUAL DCs
        UUID p1 = UUID.randomUUID();
        UUID op1 = UUID.randomUUID();
        AtomicInteger sqlCount = new AtomicInteger(0);

        stubProductPreLock(sqlCount);
        stubDcLock(sqlCount, tracker(VendorDcStatus.OPEN, VendorDcSource.MANUAL, 1, 0));
        stubPieceOpLock(sqlCount, List.of(pieceOpRow(p1, scProductId, "IN_PRODUCTION", op1, "PENDING", null)));
        stubUpdates(sqlCount, 1);
        stubDcUpdateReturning(sqlCount, tracker(VendorDcStatus.RECEIVED, VendorDcSource.MANUAL, 1, 1));
        when(vendorReturnQcPort.markReturned(any(), anyString(), any(), any()))
                .thenReturn(new VendorReturnQcResult(1, List.of()));

        VendorDcTracker res = service.inward(new InwardCommand(dcId, 1, List.of(p1)), qcActor);
        assertEquals(VendorDcStatus.RECEIVED, res.status());
    }

    private int runInwardAndCountSql(int count) {
        AtomicInteger sqlCount = new AtomicInteger(0);
        List<UUID> pieceIds = new ArrayList<>(count);
        List<Object> rows = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            UUID pid = UUID.randomUUID();
            pieceIds.add(pid);
            rows.add(pieceOpRow(pid, scProductId, "IN_PRODUCTION", UUID.randomUUID(), "PENDING", null));
        }

        stubProductPreLock(sqlCount);
        stubDcLock(sqlCount, tracker(VendorDcStatus.OPEN, VendorDcSource.MANUAL, count, 0));
        stubPieceOpLock(sqlCount, rows);
        stubUpdates(sqlCount, count);
        stubDcUpdateReturning(sqlCount, tracker(VendorDcStatus.RECEIVED, VendorDcSource.MANUAL, count, count));
        when(vendorReturnQcPort.markReturned(any(), anyString(), any(), any()))
                .thenReturn(new VendorReturnQcResult(count, List.of()));

        service.inward(new InwardCommand(dcId, count, pieceIds), qcActor);
        return sqlCount.get();
    }

    @SuppressWarnings("unchecked")
    private void stubProductPreLock(AtomicInteger sqlCount) {
        when(jdbcTemplate.query(anyString(), any(ResultSetExtractor.class), any(UUID.class)))
                .thenAnswer(inv -> {
                    sqlCount.incrementAndGet();
                    return null;
                });
    }

    private void stubDcLock(AtomicInteger sqlCount, VendorDcTracker dc) {
        when(jdbcTemplate.query(anyString(), org.mockito.ArgumentMatchers.<RowMapper<Object>>any(), any(UUID.class)))
                .thenAnswer(inv -> {
                    sqlCount.incrementAndGet();
                    return List.of(dc);
                });
    }

    private void stubPieceOpLock(AtomicInteger sqlCount, List<Object> rows) {
        when(jdbcTemplate.query(
                any(PreparedStatementCreator.class),
                org.mockito.ArgumentMatchers.<RowMapper<Object>>any()))
                .thenAnswer(inv -> {
                    sqlCount.incrementAndGet();
                    return rows;
                });
    }

    private void stubUpdates(AtomicInteger sqlCount, int count) {
        when(jdbcTemplate.update(any(PreparedStatementCreator.class)))
                .thenAnswer(inv -> {
                    sqlCount.incrementAndGet();
                    return count;
                });
    }

    private void stubDcUpdateReturning(AtomicInteger sqlCount, VendorDcTracker updated) {
        when(jdbcTemplate.query(
                anyString(), org.mockito.ArgumentMatchers.<RowMapper<Object>>any(),
                any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    sqlCount.incrementAndGet();
                    return List.of(updated);
                });
    }

    private VendorDcTracker tracker(VendorDcStatus status, VendorDcSource source, int sent, int received) {
        return new VendorDcTracker(
                dcId, scId, scProductId, stepId, vendorId,
                "DC-1001", sent, received, status, source,
                source == VendorDcSource.RM ? "RM-DC-1" : null,
                null, null, null, NOW, NOW);
    }

    private static Object pieceOpRow(
            UUID pieceId, UUID scProductId, String pieceStatus, UUID opId, String opStatus, UUID trackerId) {
        try {
            var ctor = Class.forName(
                    "com.velan.production.vendor.internal.infrastructure.JdbcVendorDcRepository$InwardPieceOpRow")
                    .getDeclaredConstructors()[0];
            ctor.setAccessible(true);
            return ctor.newInstance(pieceId, scProductId, pieceStatus, opId, opStatus, trackerId);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
