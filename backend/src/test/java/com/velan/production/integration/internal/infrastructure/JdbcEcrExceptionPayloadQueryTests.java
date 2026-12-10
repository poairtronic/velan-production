package com.velan.production.integration.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.integration.internal.infrastructure.JdbcEcrExceptionPayloadQuery.ExceptionPayloadSourceRow;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;

class JdbcEcrExceptionPayloadQueryTests {

    @Test
    @SuppressWarnings("unchecked")
    void load150IdsExecutesAtMostTwoSqlStatements() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ObjectProvider<JdbcTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(jdbc);

        List<UUID> ids = IntStream.range(0, 150).mapToObj(i -> UUID.randomUUID()).toList();
        ExceptionPayloadSourceRow sample = new ExceptionPayloadSourceRow(
                ids.get(0), "EXECUTED", "REJECT_AND_RESTART", "SC-1", "PO-1",
                "Body", "SC-1-P001", "Op1", null, "QC1", "QC_FAIL", "reason", List.of());

        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class)))
                .thenReturn(List.of(sample));

        JdbcEcrExceptionPayloadQuery query = new JdbcEcrExceptionPayloadQuery(provider);
        List<ExceptionPayloadSourceRow> result = query.load(ids);

        assertEquals(1, result.size());
        verify(jdbc, times(1)).query(any(PreparedStatementCreator.class), any(RowMapper.class));
        verify(jdbc, times(1)).query(any(PreparedStatementCreator.class), any(RowCallbackHandler.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void loadEmptyListExecutesZeroSqlStatements() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ObjectProvider<JdbcTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(jdbc);

        JdbcEcrExceptionPayloadQuery query = new JdbcEcrExceptionPayloadQuery(provider);
        assertTrue(query.load(List.of()).isEmpty());
        verify(jdbc, times(0)).query(any(PreparedStatementCreator.class), any(RowMapper.class));
    }

    @Test
    void sql2ScopesMeasurementValuesToExceptionPieceOperationIdOnly() throws Exception {
        String src = Files.readString(Path.of(
                "src/main/java/com/velan/production/integration/internal/infrastructure/JdbcEcrExceptionPayloadQuery.java"));
        assertTrue(src.contains("JOIN measurement_values mv ON mv.piece_operation_id = qe.piece_operation_id"));
        assertTrue(src.contains("AND qe.executed_at IS NOT NULL"));
        assertTrue(src.contains("AND qe.status IN ('EXECUTED', 'RESOLVED')"));
        assertTrue(src.contains("AND mv.result = 'FAIL'"));
    }
}
