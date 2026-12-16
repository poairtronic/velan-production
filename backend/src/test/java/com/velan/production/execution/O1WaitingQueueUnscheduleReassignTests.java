package com.velan.production.execution;

import com.velan.production.execution.internal.application.WaitingQueueService;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ValidationException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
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
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Integer.class))).thenReturn(1);
        WaitingQueueService service = new WaitingQueueService(jdbc, audit);

        assertThrows(ConflictException.class,
                () -> service.unschedule(List.of(UUID.randomUUID()), "Operator absent today", UUID.randomUUID()));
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
    }
}
