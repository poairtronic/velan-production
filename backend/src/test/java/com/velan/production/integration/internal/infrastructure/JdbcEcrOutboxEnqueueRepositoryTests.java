package com.velan.production.integration.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.integration.api.EcrOutboxEnqueuePort.EnqueueResult;
import com.velan.production.integration.api.domain.EcrConnectorMode;
import com.velan.production.integration.internal.application.EcrExceptionPayloadBuilder;
import com.velan.production.integration.internal.infrastructure.IntegrationProperties.EcrProperties;
import com.velan.production.integration.internal.infrastructure.JdbcEcrExceptionPayloadQuery.ExceptionPayloadSourceRow;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.json.JsonMapper;

class JdbcEcrOutboxEnqueueRepositoryTests {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static ExceptionPayloadSourceRow row(UUID id, UUID scId, String status, Instant executedAt, String po) {
        return new ExceptionPayloadSourceRow(
                id, scId, status, executedAt, "REJECT_AND_RESTART",
                "SC-2026-01", po, "Hydraulic Body", "SC-2026-01-P001",
                "Boring", null, "Ravi QC", "QC_FAIL", "Oversize", List.of());
    }

    @SuppressWarnings("unchecked")
    private static JdbcEcrOutboxEnqueueRepository repoWithMocks(
            JdbcTemplate jdbc,
            JdbcEcrExceptionPayloadQuery query) {
        ObjectProvider<JdbcTemplate> jdbcProvider = mock(ObjectProvider.class);
        when(jdbcProvider.getIfAvailable()).thenReturn(jdbc);
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(FIXED_CLOCK);
        return new JdbcEcrOutboxEnqueueRepository(
                jdbcProvider,
                query,
                new EcrExceptionPayloadBuilder(),
                JsonMapper.builder().build(),
                clockProvider);
    }

    @Test
    @SuppressWarnings("unchecked")
    void enqueueOneIdInsertsOnceUpdatesOnceAndReturnsEnqueuedOne() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        UUID excId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class)))
                .thenReturn(List.of(row(excId, scId, "EXECUTED", NOW, "PO-1001")));
        when(jdbc.update(any(PreparedStatementCreator.class))).thenReturn(1, 1);

        JdbcEcrExceptionPayloadQuery query = new JdbcEcrExceptionPayloadQuery(mockProvider(jdbc));
        JdbcEcrOutboxEnqueueRepository repo = repoWithMocks(jdbc, query);

        EnqueueResult result = repo.enqueue(List.of(excId));

        assertEquals(new EnqueueResult(1, 0, 0, 0), result);
        verify(jdbc, times(1)).query(any(PreparedStatementCreator.class), any(RowMapper.class));
        verify(jdbc, times(1)).query(any(PreparedStatementCreator.class), any(RowCallbackHandler.class));
        verify(jdbc, times(2)).update(any(PreparedStatementCreator.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void enqueue150IdsUsesSameConstantSqlCountAtMostFive() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        UUID scId = UUID.randomUUID();
        List<UUID> ids = IntStream.range(0, 150).mapToObj(i -> UUID.randomUUID()).toList();
        List<ExceptionPayloadSourceRow> rows = ids.stream()
                .map(id -> row(id, scId, "EXECUTED", NOW, "PO-1001"))
                .toList();
        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class))).thenReturn(rows);
        when(jdbc.update(any(PreparedStatementCreator.class))).thenReturn(150, 150);

        JdbcEcrExceptionPayloadQuery query = new JdbcEcrExceptionPayloadQuery(mockProvider(jdbc));
        JdbcEcrOutboxEnqueueRepository repo = repoWithMocks(jdbc, query);

        EnqueueResult result = repo.enqueue(ids);

        assertEquals(new EnqueueResult(150, 0, 0, 0), result);
        // 2 payload query statements + 1 UNNEST INSERT + 1 UPDATE = 4 SQL total (<= 5)
        verify(jdbc, times(1)).query(any(PreparedStatementCreator.class), any(RowMapper.class));
        verify(jdbc, times(1)).query(any(PreparedStatementCreator.class), any(RowCallbackHandler.class));
        verify(jdbc, times(2)).update(any(PreparedStatementCreator.class));
    }

    @Test
    void duplicateEnqueueCountsSkippedAlreadyQueuedAndStillLinks() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        JdbcEcrExceptionPayloadQuery query = mock(JdbcEcrExceptionPayloadQuery.class);
        UUID excId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        when(query.load(List.of(excId)))
                .thenReturn(List.of(row(excId, scId, "EXECUTED", NOW, "PO-1001")));
        // ON CONFLICT DO NOTHING inserts 0 rows; UPDATE still runs to link qc_exceptions.ecr_outbox_event_id
        when(jdbc.update(any(PreparedStatementCreator.class))).thenReturn(0, 1);

        JdbcEcrOutboxEnqueueRepository repo = repoWithMocks(jdbc, query);
        EnqueueResult result = repo.enqueue(List.of(excId, excId));

        assertEquals(new EnqueueResult(0, 1, 0, 0), result);
        verify(jdbc, times(2)).update(any(PreparedStatementCreator.class));
    }

    @Test
    void missingPoSkipsInsertAndUpdateAndCountsSkippedMissingPo() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        JdbcEcrExceptionPayloadQuery query = mock(JdbcEcrExceptionPayloadQuery.class);
        UUID excId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        when(query.load(List.of(excId)))
                .thenReturn(List.of(row(excId, scId, "EXECUTED", NOW, null)));

        JdbcEcrOutboxEnqueueRepository repo = repoWithMocks(jdbc, query);
        EnqueueResult result = repo.enqueue(List.of(excId));

        assertEquals(new EnqueueResult(0, 0, 1, 0), result);
        verify(jdbc, never()).update(any(PreparedStatementCreator.class));
    }

    @Test
    void resolvedExecutedEnqueuedAndNeverExecutedSkipped() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        JdbcEcrExceptionPayloadQuery query = mock(JdbcEcrExceptionPayloadQuery.class);
        UUID resolvedId = UUID.randomUUID();
        UUID openId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        when(query.load(List.of(resolvedId, openId))).thenReturn(List.of(
                row(resolvedId, scId, "RESOLVED", NOW, "PO-1001"),
                row(openId, scId, "DECIDED", null, "PO-1001")));
        when(jdbc.update(any(PreparedStatementCreator.class))).thenReturn(1, 1);

        JdbcEcrOutboxEnqueueRepository repo = repoWithMocks(jdbc, query);
        EnqueueResult result = repo.enqueue(List.of(resolvedId, openId));

        assertEquals(new EnqueueResult(1, 0, 0, 1), result);
        verify(jdbc, times(2)).update(any(PreparedStatementCreator.class));
    }

    @Test
    void disabledModeStillCreatesPendingOutboxRows() {
        assertEquals(EcrConnectorMode.DISABLED, EcrProperties.disabledDefaults().effectiveMode());
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        JdbcEcrExceptionPayloadQuery query = mock(JdbcEcrExceptionPayloadQuery.class);
        UUID excId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        when(query.load(List.of(excId)))
                .thenReturn(List.of(row(excId, scId, "EXECUTED", NOW, "PO-1001")));
        when(jdbc.update(any(PreparedStatementCreator.class))).thenReturn(1, 1);

        JdbcEcrOutboxEnqueueRepository repo = repoWithMocks(jdbc, query);
        EnqueueResult result = repo.enqueue(List.of(excId));

        assertEquals(1, result.enqueued());
        assertTrue(EcrProperties.disabledDefaults().enqueueSweepEnabled());
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<JdbcTemplate> mockProvider(JdbcTemplate jdbc) {
        ObjectProvider<JdbcTemplate> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(jdbc);
        return p;
    }
}
