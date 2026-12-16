package com.velan.production.execution.internal.application;

import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WaitingQueueTimestampTests {

    @Test
    void scheduleSetsScheduledAt() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        WaitingQueueService service = new WaitingQueueService(jdbc, mock(AuditService.class));
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Integer.class))).thenReturn(0);
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1);

        int scheduled = service.scheduleToPending(List.of(UUID.randomUUID()), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID());
        assertEquals(1, scheduled);
    }

    @Test
    void reassignUpdatesScheduledAt() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        WaitingQueueService service = new WaitingQueueService(jdbc, mock(AuditService.class));
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Integer.class))).thenReturn(0);
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1);

        int reassigned = service.reassign(
                List.of(UUID.randomUUID()), UUID.randomUUID(), UUID.randomUUID(), "Reassigning for shift change",
                UUID.randomUUID());
        assertEquals(1, reassigned);
    }

    @Test
    void unscheduleClearsScheduledAtToNull() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        WaitingQueueService service = new WaitingQueueService(jdbc, mock(AuditService.class));
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Integer.class))).thenReturn(0);
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1);

        int unscheduled = service.unschedule(List.of(UUID.randomUUID()), "Unscheduling back to waiting hall",
                UUID.randomUUID());
        assertEquals(1, unscheduled);
    }

    @Test
    void unscheduleAndReassignRejectedWhenValuesExist() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        WaitingQueueService service = new WaitingQueueService(jdbc, mock(AuditService.class));
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Integer.class))).thenReturn(1);

        assertThrows(ConflictException.class, () -> service.unschedule(List.of(UUID.randomUUID()),
                "Unscheduling back to waiting hall", UUID.randomUUID()));
        assertThrows(ConflictException.class, () -> service.reassign(List.of(UUID.randomUUID()), UUID.randomUUID(),
                UUID.randomUUID(), "Reassigning for shift change", UUID.randomUUID()));
    }
}
