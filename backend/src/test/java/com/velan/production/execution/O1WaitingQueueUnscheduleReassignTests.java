package com.velan.production.execution;

import com.velan.production.execution.internal.application.WaitingQueueService;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ValidationException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import org.mockito.ArgumentCaptor;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class O1WaitingQueueUnscheduleReassignTests {

    @Test
    void unscheduleRequiresReasonAtLeast10Chars() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        AuditService audit = mock(AuditService.class);
        WaitingQueueService service = new WaitingQueueService(jdbc, audit);

        assertThrows(ValidationException.class,
                () -> service.unschedule(List.of(UUID.randomUUID()), "short", UUID.randomUUID()));
    }

    @Test
    void unscheduleBlockedWhenOperatorValuesExist() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        AuditService audit = mock(AuditService.class);
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Integer.class)))
                .thenReturn(0, 1);
        WaitingQueueService service = new WaitingQueueService(jdbc, audit);

        assertThrows(ConflictException.class,
                () -> service.unschedule(List.of(UUID.randomUUID()), "Operator absent today", UUID.randomUUID()));

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(2))
                .queryForObject(sqlCaptor.capture(), any(MapSqlParameterSource.class), eq(Integer.class));
        List<String> queries = sqlCaptor.getAllValues();
        assertFalse(queries.get(0).contains("'IN_PROGRESS'"));
        assertTrue(queries.get(0).contains("'QC_PENDING'"));
        assertTrue(queries.get(1).contains("FROM operator_values"));
        assertFalse(queries.get(1).contains("piece_operation_values"));
    }

    @Test
    void unscheduleBlockedWhenProgressedPastScheduling() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        AuditService audit = mock(AuditService.class);
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Integer.class))).thenReturn(1);
        WaitingQueueService service = new WaitingQueueService(jdbc, audit);

        assertThrows(ConflictException.class,
                () -> service.unschedule(List.of(UUID.randomUUID()), "Operator absent today", UUID.randomUUID()));

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForObject(sqlCaptor.capture(), any(MapSqlParameterSource.class), eq(Integer.class));
        String statusSql = sqlCaptor.getValue();
        assertFalse(statusSql.contains("'IN_PROGRESS'"));
        assertTrue(statusSql.contains("'QC_IN_PROGRESS'"));
        assertTrue(statusSql.contains("'PASSED'"));
    }

    @Test
    void reassignBlockedWhenOperatorValuesExist() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        AuditService audit = mock(AuditService.class);
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Integer.class))).thenReturn(2);
        WaitingQueueService service = new WaitingQueueService(jdbc, audit);

        assertThrows(ConflictException.class,
                () -> service.reassign(List.of(UUID.randomUUID()), UUID.randomUUID(), UUID.randomUUID(),
                        "Reassigning to shift B", UUID.randomUUID()));

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForObject(sqlCaptor.capture(), any(MapSqlParameterSource.class), eq(Integer.class));
        assertTrue(sqlCaptor.getValue().contains("FROM operator_values"));
        assertFalse(sqlCaptor.getValue().contains("piece_operation_values"));
    }
}
