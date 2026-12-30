package com.velan.production.execution;

import com.velan.production.execution.internal.application.WaitingQueueService;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WaitingQueueServiceTest {

    private NamedParameterJdbcTemplate jdbc;
    private AuditService auditService;
    private WaitingQueueService service;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        auditService = mock(AuditService.class);
        service = new WaitingQueueService(jdbc, auditService);
    }

    @Test
    @SuppressWarnings("unchecked")
    void listWaitingQueueDelegatesToJdbc() {
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(List.of());
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), org.mockito.ArgumentMatchers.eq(Long.class)))
                .thenReturn(0L);
        assertThat(service.listWaitingQueue(null, null, null, null, null, 0, 20).items()).isEmpty();
    }

    @Test
    void scheduleRejectsEmptyList() {
        assertThatThrownBy(() -> service.scheduleToPending(List.of(), null, null, UUID.randomUUID()))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void scheduleUpdatesAndAudits() {
        UUID po1 = UUID.randomUUID();
        UUID po2 = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        UUID entryId = UUID.randomUUID();
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(2);
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class))).thenReturn(List.of(
                java.util.Map.of("piece_op_id", po1, "sc_id", scId, "sc_product_id", prodId,
                        "snapshot_step_id", stepId, "operation_id", opId),
                java.util.Map.of("piece_op_id", po2, "sc_id", scId, "sc_product_id", prodId,
                        "snapshot_step_id", stepId, "operation_id", opId)));
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class),
                org.mockito.ArgumentMatchers.eq(UUID.class))).thenReturn(List.of(entryId));
        int count = service.scheduleToPending(
                List.of(po1, po2),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID());
        assertThat(count).isEqualTo(2);
        verify(auditService).record(any());
    }
}
