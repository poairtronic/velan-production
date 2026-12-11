package com.velan.production.vendor.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.vendor.internal.domain.RmDcLineKey;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ResolutionContext;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ScCandidate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;

class JdbcRmVendorDcConsumerRepositoryOfflineTests {

    @Test
    @SuppressWarnings("unchecked")
    void loadBatchResolutionContextUsesConstantQueryBudgetRegardlessOfBatchSize() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ScCandidate sc = new ScCandidate(UUID.randomUUID(), "rm-sc-1", "SC-1", false);
        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class)))
                .thenReturn(List.of(sc))
                .thenReturn(List.of())
                .thenReturn(List.of());
        when(jdbc.query(any(String.class), any(RowMapper.class))).thenReturn(List.of());

        JdbcRmVendorDcConsumerRepository repo = new JdbcRmVendorDcConsumerRepository(jdbc);
        ResolutionContext ctx = repo.loadBatchResolutionContext(
                List.of("rm-sc-1", "rm-sc-2", "rm-sc-3", "rm-sc-4", "rm-sc-5"),
                List.of("SC-1", "SC-2", "SC-3", "SC-4", "SC-5"));

        assertEquals(1, ctx.scCandidates().size());
        verify(jdbc, times(3)).query(any(PreparedStatementCreator.class), any(RowMapper.class));
        verify(jdbc, times(1)).query(any(String.class), any(RowMapper.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void loadExistingRmTrackersUsesSingleQueryPerBatch() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(any(PreparedStatementCreator.class), any(RowMapper.class))).thenReturn(List.of());

        JdbcRmVendorDcConsumerRepository repo = new JdbcRmVendorDcConsumerRepository(jdbc);
        var existing = repo.loadExistingRmTrackers(List.of(
                new RmDcLineKey("dc-1", "l1"),
                new RmDcLineKey("dc-1", "l2"),
                new RmDcLineKey("dc-2", "l1")));

        assertTrue(existing.isEmpty());
        verify(jdbc, times(1)).query(any(PreparedStatementCreator.class), any(RowMapper.class));
    }
}
