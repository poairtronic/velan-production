package com.velan.production.integration.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.integration.api.EcrAttentionQueryPort.AttentionReason;
import com.velan.production.integration.api.EcrAttentionQueryPort.EcrAttentionItem;
import com.velan.production.shared.persistence.PageQuery;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class JdbcEcrAttentionQueryRepositoryTests {

    @Test
    @SuppressWarnings("unchecked")
    void findAttentionItemsExecutesAtMostTwoSqlStatementsAndExcludesSentAndCancelledSc() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ObjectProvider<JdbcTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(jdbc);

        when(jdbc.queryForObject(anyString(), eq(Long.class))).thenReturn(3L);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(0L), eq(50))).thenReturn(List.of(
                new EcrAttentionItem(UUID.randomUUID(), AttentionReason.MISSING_PO, "SC-1", "Body", "SN-1", "REJECT_AND_RESTART", Instant.now(), null, null),
                new EcrAttentionItem(UUID.randomUUID(), AttentionReason.DEAD_LETTER, "SC-2", "Body", "SN-2", "RETURN_TO_EARLIER_OPERATION", Instant.now(), "DEAD_LETTER", "HTTP 400"),
                new EcrAttentionItem(UUID.randomUUID(), AttentionReason.AMBIGUOUS_TIMEOUT, "SC-3", "Body", "SN-3", "EXTRA_PROCESS", Instant.now(), "AMBIGUOUS_TIMEOUT", "Read timed out")));

        JdbcEcrAttentionQueryRepository repo = new JdbcEcrAttentionQueryRepository(provider);
        PageQuery.PageResult<EcrAttentionItem> page = repo.findAttentionItems(0, 50);

        assertEquals(3, page.items().size());
        assertEquals(3L, page.totalElements());
        verify(jdbc, times(1)).queryForObject(anyString(), eq(Long.class));
        verify(jdbc, times(1)).query(anyString(), any(RowMapper.class), eq(0L), eq(50));

        String src = Files.readString(Path.of(
                "src/main/java/com/velan/production/integration/internal/infrastructure/JdbcEcrAttentionQueryRepository.java"));
        assertTrue(src.contains("AND sh.status <> 'CANCELLED'"));
        assertTrue(src.contains("AND COALESCE(latest_disp.disposition, '') <> 'CONTINUE'"));
        assertTrue(src.contains("qe.ecr_status IN ('DEAD_LETTER', 'AMBIGUOUS_TIMEOUT')"));
        assertTrue(src.contains("qe.ecr_outbox_event_id IS NULL"));
    }

    private static <T> T any(Class<T> type) {
        return org.mockito.ArgumentMatchers.any(type);
    }
}
