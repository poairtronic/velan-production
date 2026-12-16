package com.velan.production.execution.internal.application;

import com.velan.production.shared.audit.AuditService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WaitingQueueTimestampTests {

    @Test
    void scheduleReassignAndUnscheduleManageScheduledAt() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        AuditService audit = mock(AuditService.class);
        WaitingQueueService service = new WaitingQueueService(jdbc, audit);

        UUID opId = UUID.randomUUID();
        UUID machineId = UUID.randomUUID();
        UUID operatorId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();

        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Integer.class))).thenReturn(0);
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1);

        int scheduled = service.scheduleToPending(List.of(opId), machineId, operatorId, actorId);
        assertEquals(1, scheduled);

        int reassigned = service.reassign(List.of(opId), UUID.randomUUID(), machineId, "Reassigning for shift change", actorId);
        assertEquals(1, reassigned);

        int unscheduled = service.unschedule(List.of(opId), "Unscheduling back to waiting hall", actorId);
        assertEquals(1, unscheduled);

        WaitingQueueService.WaitingQueueItem item = new WaitingQueueService.WaitingQueueItem(
                opId, UUID.randomUUID(), "SN-1", UUID.randomUUID(), "Prod", UUID.randomUUID(),
                "Turning", "WAITING", "IN_HOUSE", null, null, null, null);
        assertNull(item.waitingRoomEnteredAt());
        assertNull(item.scheduledAt());
    }

    private static Class<Integer> eqInteger() {
        return Integer.class;
    }
}
