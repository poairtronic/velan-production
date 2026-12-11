package com.velan.production.quality.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.velan.production.quality.internal.domain.QcExecutionRepository;
import com.velan.production.quality.internal.infrastructure.JdbcQcExecutionRepository;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;

class QcExecutionQ34TenTests {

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
        assertTrue(sql.contains("'PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'CANCELLED'"),
                "Resolved statuses include PASSED, CONCESSION_ACCEPTED, BYPASSED");
        assertTrue(sql.contains("'SUPERSEDED', 'RESOLVED_BY_EXTRA'"));
    }
}
