package com.velan.production.quality.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.velan.production.quality.api.domain.PmDispositionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class JdbcQcExceptionRepositorySqlTests {

    @SuppressWarnings("unchecked")
    private JdbcQcExceptionRepository createRepo(JdbcTemplate jdbc) {
        ObjectProvider<JdbcTemplate> provider = mock(ObjectProvider.class);
        org.mockito.Mockito.when(provider.getIfAvailable()).thenReturn(jdbc);
        return new JdbcQcExceptionRepository(provider);
    }

    @Test
    @SuppressWarnings("unchecked")
    void findQuarantinedForPm_usesLatestDispositionAndFilters() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        JdbcQcExceptionRepository repo = createRepo(jdbc);

        repo.findQuarantinedForPm(UUID.randomUUID(), null, null, QcExceptionStatus.OPEN, 0, 50);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sqlCaptor.capture(), any(RowMapper.class), any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        String sql = sqlCaptor.getValue();
        assertTrue(sql.contains("FROM qc_exceptions qe"));
        assertTrue(sql.contains("LEFT JOIN LATERAL"));
        assertTrue(sql.contains("FROM pm_dispositions pd"));
    }

    @Test
    void recordDisposition_checksVersionAndOpenOrDecidedStatus() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        JdbcQcExceptionRepository repo = createRepo(jdbc);

        repo.recordDisposition(UUID.randomUUID(), 1L);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sqlCaptor.capture(), any(UUID.class), any(Long.class));
        String sql = sqlCaptor.getValue();
        assertTrue(sql.contains("SET status = 'DECIDED'"));
        assertTrue(sql.contains("status IN ('OPEN', 'DECIDED')"));
    }

    @Test
    void appendDispositionHistory_insertsIntoPmDispositions() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        JdbcQcExceptionRepository repo = createRepo(jdbc);

        repo.appendDispositionHistory(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                PmDispositionType.CONTINUE, "Valid reason", UUID.randomUUID(), Instant.now());

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sqlCaptor.capture(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        assertTrue(sqlCaptor.getValue().contains("INSERT INTO pm_dispositions"));
    }
}
