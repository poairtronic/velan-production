package com.velan.production.quality.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.velan.production.quality.internal.domain.QcExecutionRepository;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;

class JdbcQcExecutionRepositorySqlTests {

    private static final Instant NOW = Instant.parse("2026-12-09T09:50:00Z");

    private JdbcTemplate jdbcTemplate;
    private JdbcQcExecutionRepository repository;
    private Connection connection;
    private PreparedStatement preparedStatement;
    private List<String> capturedSqls;

    @BeforeEach
    void setUp() throws Exception {
        jdbcTemplate = mock(JdbcTemplate.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<JdbcTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(jdbcTemplate);
        repository = new JdbcQcExecutionRepository(provider);

        connection = mock(Connection.class);
        preparedStatement = mock(PreparedStatement.class);
        capturedSqls = new ArrayList<>();
        when(connection.prepareStatement(anyString())).thenAnswer(inv -> {
            capturedSqls.add(inv.getArgument(0));
            return preparedStatement;
        });
        when(connection.createArrayOf(anyString(), any(Object[].class))).thenReturn(mock(Array.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void vendorAndReleaseAndNextPendingSqlAreSetBasedAndCorrect() throws Exception {
        UUID opId = UUID.randomUUID();
        UUID pieceId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();

        ArgumentCaptor<PreparedStatementCreator> pscCaptor = ArgumentCaptor.forClass(PreparedStatementCreator.class);
        when(jdbcTemplate.query(pscCaptor.capture(), any(RowMapper.class))).thenReturn(List.of());
        when(jdbcTemplate.update(pscCaptor.capture())).thenReturn(1);

        repository.lockPieceOperationsForQcOpen(List.of(opId));
        repository.lockVendorPieceOperationsForReturn(List.of(opId));
        repository.findNextPendingOperationsForPieces(List.of(pieceId));
        repository.markPieceOperationsQcInProgressFromStatuses(
                List.of(opId), Set.of("QC_PENDING", "PENDING"), actorId, NOW);
        repository.markVendorPieceOperationsQcPending(List.of(opId), NOW);
        repository.deleteAllDraftMeasurementValues(List.of(opId));
        repository.releaseClaimedQcInspections(List.of(opId));
        repository.releasePieceOperationsFromQc(
                List.of(new QcExecutionRepository.QcPieceOperationReleaseUpdate(opId, "QC_PENDING")));
        repository.markPieceOperationsQcDecided(
                List.of(new QcExecutionRepository.QcPieceOperationDecisionUpdate(opId, "PASSED")),
                true, actorId, NOW);

        for (PreparedStatementCreator psc : pscCaptor.getAllValues()) {
            psc.createPreparedStatement(connection);
        }

        assertEquals(9, capturedSqls.size());

        // 0: lockPieceOperationsForQcOpen includes vendor tracker, prev op, and operator submitters
        assertTrue(capturedSqls.get(0).contains("vendor_dc_trackers"));
        assertTrue(capturedSqls.get(0).contains("previous_operation_status"));
        assertTrue(capturedSqls.get(0).contains("operator_submitter_ids"));

        // 1: lockVendorPieceOperationsForReturn locks pc, po and joins vendor_dc_trackers
        assertTrue(capturedSqls.get(1).contains("FOR UPDATE OF pc, po"));
        assertTrue(capturedSqls.get(1).contains("vendor_dc_trackers"));

        // 2: findNextPendingOperationsForPieces guards BR-065 + Q34-10 sequential steps (incl. VENDOR)
        assertTrue(capturedSqls.get(2).contains("o.kind = 'VENDOR'"));
        assertFalse(capturedSqls.get(2).contains("prev_o.kind IN ('IN_HOUSE', 'QC')"));
        assertTrue(capturedSqls.get(2).contains("(prev_spts.scoped_piece_id IS NULL OR prev_spts.scoped_piece_id = po.piece_id)"));

        // 3: markPieceOperationsQcInProgressFromStatuses uses ANY(?)
        assertTrue(capturedSqls.get(3).contains("status = ANY(?)"));

        // 4: markVendorPieceOperationsQcPending sets QC_PENDING and submitted_at
        assertTrue(capturedSqls.get(4).contains("status = 'QC_PENDING'"));
        assertTrue(capturedSqls.get(4).contains("submitted_at = ?"));

        // 5: deleteAllDraftMeasurementValues deletes only DRAFT
        assertTrue(capturedSqls.get(5).contains("DELETE FROM measurement_values"));
        assertTrue(capturedSqls.get(5).contains("status = 'DRAFT'"));

        // 6: releaseClaimedQcInspections resets decision to SCHEDULED
        assertTrue(capturedSqls.get(6).contains("decision = 'SCHEDULED'"));
        assertTrue(capturedSqls.get(6).contains("started_at = NULL"));

        // 7: releasePieceOperationsFromQc clears qc_started_* using UNNEST
        assertTrue(capturedSqls.get(7).contains("qc_started_at = NULL"));
        assertTrue(capturedSqls.get(7).contains("qc_started_by = NULL"));

        // 8: markPieceOperationsQcDecided for VENDOR stamps submitted_at = COALESCE(po.submitted_at, ?)
        assertTrue(capturedSqls.get(8).contains("submitted_at = COALESCE(po.submitted_at, ?)"));
    }
}
