package com.velan.production.quality.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.order.api.StepTolerancesReadPort;
import com.velan.production.quality.api.OpenQcPieceOperationsRequest;
import com.velan.production.quality.api.OpenQcPieceOperationsResponse;
import com.velan.production.quality.api.SubmitQcPieceOperationsRequest;
import com.velan.production.quality.internal.domain.QcExecutionRepository;
import com.velan.production.quality.internal.domain.QcValueStatus;
import com.velan.production.quality.internal.infrastructure.JdbcQcExecutionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.SectionScope;
import com.velan.production.shared.security.SectionScopeResolver;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.json.JsonMapper;

class QcExecutionQ34TenTests {

    private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");

    @Test
    @SuppressWarnings("unchecked")
    void findNextPendingOperationsForPiecesBlocksInHouseWhenEarlierVendorOrInHouseIsUnresolved() throws Exception {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        ObjectProvider<JdbcTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(jdbcTemplate);
        JdbcQcExecutionRepository repository = new JdbcQcExecutionRepository(provider);

        AtomicReference<String> capturedSql = new AtomicReference<>();
        Connection con = mock(Connection.class);
        PreparedStatement ps = mock(PreparedStatement.class);
        Array uuidArray = mock(Array.class);
        when(con.prepareStatement(anyString())).thenAnswer(inv -> {
            capturedSql.set(inv.getArgument(0));
            return ps;
        });
        when(con.createArrayOf(anyString(), any(Object[].class))).thenReturn(uuidArray);

        UUID pieceId = UUID.randomUUID();
        UUID nextOpId = UUID.randomUUID();
        UUID nextStepId = UUID.randomUUID();
        when(jdbcTemplate.query(any(PreparedStatementCreator.class), any(RowMapper.class))).thenAnswer(inv -> {
            PreparedStatementCreator psc = inv.getArgument(0);
            psc.createPreparedStatement(con);
            RowMapper<QcExecutionRepository.NextOperationCandidateRow> mapper = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getObject("piece_id", UUID.class)).thenReturn(pieceId);
            when(rs.getObject("next_piece_operation_id", UUID.class)).thenReturn(nextOpId);
            when(rs.getObject("next_snapshot_step_id", UUID.class)).thenReturn(nextStepId);
            when(rs.getInt("next_step_order")).thenReturn(30);
            when(rs.getString("next_operation_kind")).thenReturn("IN_HOUSE");
            return List.of(mapper.mapRow(rs, 0));
        });

        List<QcExecutionRepository.NextOperationCandidateRow> rows =
                repository.findNextPendingOperationsForPieces(List.of(pieceId));

        assertEquals(1, rows.size());
        assertEquals(nextOpId, rows.getFirst().nextPieceOperationId());

        String sql = capturedSql.get();
        assertFalse(sql.contains("prev_o.kind IN ('IN_HOUSE', 'QC')"),
                "Q34-10: earlier VENDOR steps must also block downstream IN_HOUSE/QC readiness");
        assertTrue(sql.contains("(prev_spts.scoped_piece_id IS NULL OR prev_spts.scoped_piece_id = po.piece_id)"),
                "Q34-10: only steps applicable to the piece should block");
        assertTrue(sql.contains("o.kind = 'VENDOR'"),
                "VENDOR next steps still stay PENDING and are returned as VENDOR candidates");
        assertTrue(sql.contains("'PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'CANCELLED'"));
        assertTrue(sql.contains("'SUPERSEDED', 'RESOLVED_BY_EXTRA'"));
    }

    @Test
    void afterOutOfOrderVendorPassLastEarlierInOrderPassReadiesStepAfterVendor() {
        QcExecutionRepository repo = mock(QcExecutionRepository.class);
        QcExecutionService service = buildService(repo, mock(QcExceptionService.class));
        AuthenticatedUser qc = new AuthenticatedUser(UUID.randomUUID(), "qc@velan.local", List.of("QC"), false);

        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID step1Id = UUID.randomUUID();
        UUID step3Id = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID op1Id = UUID.randomUUID();
        UUID op3Id = UUID.randomUUID();

        stubSubmitPass(repo, scId, prodId, step1Id, "IN_HOUSE", pieceId, op1Id, 10, qc);
        when(repo.findNextPendingOperationsForPieces(List.of(pieceId))).thenReturn(List.of(
                new QcExecutionRepository.NextOperationCandidateRow(pieceId, op3Id, step3Id, 30, "IN_HOUSE")));

        service.submit(
                new SubmitQcPieceOperationsRequest(
                        prodId, step1Id,
                        List.of(new SubmitQcPieceOperationsRequest.SubmitRowRef(op1Id, 1L))),
                "idem-q3410-a",
                qc);

        verify(repo).markPieceOperationsReady(List.of(op3Id));
    }

    @Test
    void earlierPendingVendorStepBlocksFollowingInHouseStep() {
        QcExecutionRepository repo = mock(QcExecutionRepository.class);
        QcExecutionService service = buildService(repo, mock(QcExceptionService.class));
        AuthenticatedUser qc = new AuthenticatedUser(UUID.randomUUID(), "qc@velan.local", List.of("QC"), false);

        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID step1Id = UUID.randomUUID();
        UUID step2VendorId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID op1Id = UUID.randomUUID();
        UUID op2VendorId = UUID.randomUUID();

        stubSubmitPass(repo, scId, prodId, step1Id, "IN_HOUSE", pieceId, op1Id, 10, qc);
        when(repo.findNextPendingOperationsForPieces(List.of(pieceId))).thenReturn(List.of(
                new QcExecutionRepository.NextOperationCandidateRow(pieceId, op2VendorId, step2VendorId, 20, "VENDOR")));

        service.submit(
                new SubmitQcPieceOperationsRequest(
                        prodId, step1Id,
                        List.of(new SubmitQcPieceOperationsRequest.SubmitRowRef(op1Id, 1L))),
                "idem-q3410-b",
                qc);

        verify(repo, never()).markPieceOperationsReady(any());
    }

    @Test
    void normalInOrderQcPassReadiesNextInHouseStepUnchanged() {
        QcExecutionRepository repo = mock(QcExecutionRepository.class);
        QcExecutionService service = buildService(repo, mock(QcExceptionService.class));
        AuthenticatedUser qc = new AuthenticatedUser(UUID.randomUUID(), "qc@velan.local", List.of("QC"), false);

        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID step1Id = UUID.randomUUID();
        UUID step2Id = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID op1Id = UUID.randomUUID();
        UUID op2Id = UUID.randomUUID();

        stubSubmitPass(repo, scId, prodId, step1Id, "QC", pieceId, op1Id, 10, qc);
        when(repo.findNextPendingOperationsForPieces(List.of(pieceId))).thenReturn(List.of(
                new QcExecutionRepository.NextOperationCandidateRow(pieceId, op2Id, step2Id, 20, "IN_HOUSE")));

        service.submit(
                new SubmitQcPieceOperationsRequest(
                        prodId, step1Id,
                        List.of(new SubmitQcPieceOperationsRequest.SubmitRowRef(op1Id, 1L))),
                "idem-q3410-c",
                qc);

        verify(repo).markPieceOperationsReady(List.of(op2Id));
    }

    @Test
    void qcPassOfTaggedVendorOpFollowsQ34TenReadiness() {
        QcExecutionRepository repo = mock(QcExecutionRepository.class);
        QcExecutionService service = buildService(repo, mock(QcExceptionService.class));
        AuthenticatedUser qc = new AuthenticatedUser(UUID.randomUUID(), "qc@velan.local", List.of("QC"), false);

        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID vendorStepId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID vendorOpId = UUID.randomUUID();

        stubSubmitPass(repo, scId, prodId, vendorStepId, "VENDOR", pieceId, vendorOpId, 20, qc);
        // Earlier IN_HOUSE step is still READY -> Q34-10 returns empty (readies nothing)
        when(repo.findNextPendingOperationsForPieces(List.of(pieceId))).thenReturn(List.of());

        service.submit(
                new SubmitQcPieceOperationsRequest(
                        prodId, vendorStepId,
                        List.of(new SubmitQcPieceOperationsRequest.SubmitRowRef(vendorOpId, 1L))),
                "idem-q3410-vendor-pass",
                qc);

        verify(repo, never()).markPieceOperationsReady(any());
    }

    @Test
    void qcFailOfTaggedVendorOpOpensExceptionAsNormal() {
        QcExecutionRepository repo = mock(QcExecutionRepository.class);
        QcExceptionService excService = mock(QcExceptionService.class);
        QcExecutionService service = buildService(repo, excService);
        AuthenticatedUser qc = new AuthenticatedUser(UUID.randomUUID(), "qc@velan.local", List.of("QC"), false);

        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID vendorStepId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID vendorOpId = UUID.randomUUID();
        UUID paramId = UUID.randomUUID();
        UUID inspId = UUID.randomUUID();

        when(repo.lockStepContext(prodId, vendorStepId)).thenReturn(Optional.of(
                new QcExecutionRepository.QcStepContextRow(
                        scId, prodId, vendorStepId, UUID.randomUUID(), UUID.randomUUID(), "VENDOR", "ACTIVE")));
        when(repo.lockPieceOperationsForQcGrid(List.of(vendorOpId))).thenReturn(List.of(
                new QcExecutionRepository.QcPieceOperationRow(
                        vendorOpId, scId, pieceId, prodId, vendorStepId, 20, "SN-01",
                        "QC_IN_PROGRESS", "IN_PRODUCTION", qc.userId(), "qc", NOW, null, null, 1L,
                        inspId, UUID.randomUUID(), "RECEIVED", "PASSED", Set.of())));
        when(repo.findStepParameterSpecs(vendorStepId)).thenReturn(List.of(
                new QcExecutionRepository.QcStepParameterSpecRow(
                        paramId, "LEN", "Length", "DYNAMIC", "NUMERIC", false,
                        null, null, null, java.math.BigDecimal.ONE, java.math.BigDecimal.TEN,
                        java.math.BigDecimal.valueOf(20), null)));
        when(repo.findMeasurementValuesByPieceOperationIds(List.of(vendorOpId))).thenReturn(List.of(
                new QcExecutionRepository.MeasurementValueRow(
                        UUID.randomUUID(), inspId, vendorOpId, paramId, QcValueStatus.DRAFT,
                        java.math.BigDecimal.valueOf(50), null, null, null, null, null,
                        "FAIL", NOW, qc.userId(), null, null)));
        when(repo.lockPiecesByIdOrder(List.of(pieceId))).thenReturn(List.of(
                new QcExecutionRepository.QcPieceLockRow(pieceId, scId, prodId, "IN_PRODUCTION", 1L)));
        when(repo.markPieceOperationsQcDecided(any(), anyBoolean(), any(), any())).thenReturn(1);
        when(repo.markQcInspectionsDecided(any(), any())).thenReturn(1);

        service.submit(
                new SubmitQcPieceOperationsRequest(
                        prodId, vendorStepId,
                        List.of(new SubmitQcPieceOperationsRequest.SubmitRowRef(vendorOpId, 1L))),
                "idem-q3410-vendor-fail",
                qc);

        verify(excService).createForFailedOperations(List.of(vendorOpId), qc.userId(), NOW);
    }

    @Test
    void untrackedFallbackWithinCapacitySucceeds() {
        QcExecutionRepository repo = mock(QcExecutionRepository.class);
        QcExecutionService service = buildService(repo, mock(QcExceptionService.class));
        AuthenticatedUser qc = new AuthenticatedUser(UUID.randomUUID(), "qc@velan.local", List.of("QC"), false);

        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID vendorStepId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();

        stubVendorOpen(repo, scId, prodId, vendorStepId, pieceId, opId);
        when(repo.checkUntrackedVendorFallbackCapacity(prodId, vendorStepId, List.of(opId)))
                .thenReturn(new QcExecutionRepository.VendorFallbackCapacity(3, 2));
        when(repo.markPieceOperationsQcInProgressFromStatuses(any(), any(), any(), any())).thenReturn(1);

        OpenQcPieceOperationsResponse res = service.open(
                new OpenQcPieceOperationsRequest(prodId, vendorStepId, List.of(opId)), "idem-fb-ok", qc);
        assertEquals(1, res.openedCount());
    }

    @Test
    void untrackedFallbackBreakingCapacityThrows409() {
        QcExecutionRepository repo = mock(QcExecutionRepository.class);
        QcExecutionService service = buildService(repo, mock(QcExceptionService.class));
        AuthenticatedUser qc = new AuthenticatedUser(UUID.randomUUID(), "qc@velan.local", List.of("QC"), false);

        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID vendorStepId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();

        stubVendorOpen(repo, scId, prodId, vendorStepId, pieceId, opId);
        when(repo.checkUntrackedVendorFallbackCapacity(prodId, vendorStepId, List.of(opId)))
                .thenReturn(new QcExecutionRepository.VendorFallbackCapacity(1, 2));

        ConflictException ex = assertThrows(ConflictException.class, () -> service.open(
                new OpenQcPieceOperationsRequest(prodId, vendorStepId, List.of(opId)), "idem-fb-409", qc));
        assertTrue(ex.getMessage().contains("inward through the DC"));
        verify(repo, never()).markPieceOperationsQcInProgressFromStatuses(any(), any(), any(), any());
    }

    @Test
    void untrackedFallbackWithNoOpenDcSucceeds() {
        QcExecutionRepository repo = mock(QcExecutionRepository.class);
        QcExecutionService service = buildService(repo, mock(QcExceptionService.class));
        AuthenticatedUser qc = new AuthenticatedUser(UUID.randomUUID(), "qc@velan.local", List.of("QC"), false);

        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID vendorStepId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();

        stubVendorOpen(repo, scId, prodId, vendorStepId, pieceId, opId);
        when(repo.checkUntrackedVendorFallbackCapacity(prodId, vendorStepId, List.of(opId)))
                .thenReturn(new QcExecutionRepository.VendorFallbackCapacity(0, 0));
        when(repo.markPieceOperationsQcInProgressFromStatuses(any(), any(), any(), any())).thenReturn(1);

        OpenQcPieceOperationsResponse res = service.open(
                new OpenQcPieceOperationsRequest(prodId, vendorStepId, List.of(opId)), "idem-fb-none", qc);
        assertEquals(1, res.openedCount());
    }

    @Test
    void getGridPopulatesDcIdDcNumberAndVendorNameForTaggedVendorOp() {
        QcExecutionRepository repo = mock(QcExecutionRepository.class);
        QcExecutionService service = buildService(repo, mock(QcExceptionService.class));
        AuthenticatedUser qc = new AuthenticatedUser(UUID.randomUUID(), "qc@velan.local", List.of("QC"), false);

        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID vendorStepId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        UUID dcId = UUID.randomUUID();

        when(repo.findStepContext(prodId, vendorStepId)).thenReturn(Optional.of(
                new QcExecutionRepository.QcStepContextRow(
                        scId, prodId, vendorStepId, UUID.randomUUID(), UUID.randomUUID(), "VENDOR", "ACTIVE")));
        when(repo.findQcInProgressPieceOperations(prodId, vendorStepId, qc.userId())).thenReturn(List.of(
                new QcExecutionRepository.QcPieceOperationRow(
                        opId, scId, pieceId, prodId, vendorStepId, 20, "SN-01",
                        "QC_IN_PROGRESS", "IN_PRODUCTION", qc.userId(), "qc", NOW, null, null, 1L,
                        UUID.randomUUID(), dcId, "RECEIVED", "PASSED", Set.of())));
        when(repo.findStepParameterSpecs(vendorStepId)).thenReturn(List.of());
        when(repo.findVendorDcInfoByTrackerIds(List.of(dcId))).thenReturn(java.util.Map.of(
                dcId, new QcExecutionRepository.QcVendorDcInfo(dcId, "DC-777", "Acme Plating")));

        com.velan.production.quality.api.QcGridResponse grid = service.getGrid(prodId, vendorStepId, qc);

        assertEquals(1, grid.rows().size());
        assertEquals(dcId, grid.rows().getFirst().dcId());
        assertEquals("DC-777", grid.rows().getFirst().dcNumber());
        assertEquals("Acme Plating", grid.rows().getFirst().vendorName());
    }

    private void stubVendorOpen(
            QcExecutionRepository repo, UUID scId, UUID prodId, UUID vendorStepId, UUID pieceId, UUID opId) {
        when(repo.lockStepContext(prodId, vendorStepId)).thenReturn(Optional.of(
                new QcExecutionRepository.QcStepContextRow(
                        scId, prodId, vendorStepId, UUID.randomUUID(), UUID.randomUUID(), "VENDOR", "ACTIVE")));
        when(repo.lockPieceOperationsForQcOpen(List.of(opId))).thenReturn(List.of(
                new QcExecutionRepository.QcPieceOperationRow(
                        opId, scId, pieceId, prodId, vendorStepId, 20, "SN-01",
                        "PENDING", "IN_PRODUCTION", null, null, null, null, null, 1L,
                        null, null, null, "PASSED", Set.of())));
    }

    private void stubSubmitPass(
            QcExecutionRepository repo,
            UUID scId,
            UUID prodId,
            UUID stepId,
            String kind,
            UUID pieceId,
            UUID opId,
            int stepOrder,
            AuthenticatedUser qc) {
        UUID paramId = UUID.randomUUID();
        UUID inspId = UUID.randomUUID();
        when(repo.lockStepContext(prodId, stepId)).thenReturn(Optional.of(
                new QcExecutionRepository.QcStepContextRow(
                        scId, prodId, stepId, UUID.randomUUID(), UUID.randomUUID(), kind, "ACTIVE")));
        when(repo.lockPieceOperationsForQcGrid(List.of(opId))).thenReturn(List.of(
                new QcExecutionRepository.QcPieceOperationRow(
                        opId, scId, pieceId, prodId, stepId, stepOrder, "SN-01",
                        "QC_IN_PROGRESS", "IN_PRODUCTION", qc.userId(), "qc", NOW, null, null, 1L,
                        inspId,
                        "VENDOR".equals(kind) ? UUID.randomUUID() : null,
                        "VENDOR".equals(kind) ? "RECEIVED" : null,
                        "PASSED",
                        Set.of())));
        when(repo.findStepParameterSpecs(stepId)).thenReturn(List.of(
                new QcExecutionRepository.QcStepParameterSpecRow(
                        paramId, "CHK", "Check", "STATIC", "YES_NO", false,
                        null, Boolean.TRUE, null, null, null, null, null)));
        when(repo.findMeasurementValuesByPieceOperationIds(List.of(opId))).thenReturn(List.of(
                new QcExecutionRepository.MeasurementValueRow(
                        UUID.randomUUID(), inspId, opId, paramId, QcValueStatus.DRAFT,
                        null, Boolean.TRUE, null, null, null, null,
                        "PASS", NOW, qc.userId(), null, null)));
        when(repo.lockPiecesByIdOrder(List.of(pieceId))).thenReturn(List.of(
                new QcExecutionRepository.QcPieceLockRow(pieceId, scId, prodId, "IN_PRODUCTION", 1L)));
        when(repo.markPieceOperationsQcDecided(any(), anyBoolean(), any(), any())).thenReturn(1);
        when(repo.markQcInspectionsDecided(any(), any())).thenReturn(1);
        when(repo.findPiecesWithUnresolvedOperations(List.of(pieceId), List.of())).thenReturn(List.of(pieceId));
    }

    private QcExecutionService buildService(QcExecutionRepository repo, QcExceptionService excService) {
        SectionScopeResolver scopeResolver = mock(SectionScopeResolver.class);
        when(scopeResolver.resolve(any(), any())).thenReturn(SectionScope.all());
        StepTolerancesReadPort tolerancesPort = mock(StepTolerancesReadPort.class);
        when(tolerancesPort.getStepTolerances(any())).thenReturn(List.of());
        return new QcExecutionService(
                repo,
                scopeResolver,
                null,
                mock(AuditService.class),
                JsonMapper.builder().build(),
                Clock.fixed(NOW, ZoneOffset.UTC),
                tolerancesPort,
                null,
                null,
                null,
                null,
                mock(DailyPriorityEntryCompletionPort.class),
                excService);
    }
}
