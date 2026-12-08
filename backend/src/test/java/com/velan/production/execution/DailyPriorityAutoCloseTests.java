package com.velan.production.execution;

import com.velan.production.execution.api.DailyPriorityAutoClosePort;
import com.velan.production.execution.internal.application.DailyPriorityAutoCloseService;
import com.velan.production.execution.internal.application.DailyPriorityRepository;
import com.velan.production.execution.internal.domain.DailyPriorityEntry;
import com.velan.production.execution.internal.domain.DailyPriorityStatus;
import com.velan.production.order.api.CancelRecordRequest;
import com.velan.production.order.api.MaterialReasonRequest;
import com.velan.production.order.internal.application.MaterialGateRepository;
import com.velan.production.order.internal.application.MaterialStatusService;
import com.velan.production.order.internal.application.SizeCardService;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DailyPriorityAutoCloseTests {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-08T06:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);

    @Test
    void sc_cancel_closes_only_active_entries_and_audits_one_row_per_closed_entry() {
        DailyPriorityRepository repo = mock(DailyPriorityRepository.class);
        RecordingAuditService audit = new RecordingAuditService();
        DailyPriorityAutoCloseService service = new DailyPriorityAutoCloseService(repo, audit, FIXED_CLOCK);

        UUID scId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        List<DailyPriorityEntry> closedRows = List.of(
                closedEntry(scId, UUID.randomUUID(), "SC_CANCELLED"),
                closedEntry(scId, UUID.randomUUID(), "SC_CANCELLED"));
        when(repo.autoCloseActiveBySizeCard(eq(scId), eq("SC_CANCELLED"), eq(AuditService.SYSTEM_ACTOR_ID), eq(FIXED_NOW)))
                .thenReturn(closedRows);

        int count = service.closeForSizeCardCancel(scId, actorId, "corr-123");
        assertEquals(2, count);
        assertEquals(2, audit.events.size());
        assertEquals("SC_CANCELLED", audit.events.get(0).reason());
        assertEquals("SYSTEM", audit.actorRoles.get(0));
        assertEquals(AuditService.SYSTEM_ACTOR_ID, audit.actorIds.get(0));
        assertEquals("corr-123", audit.events.get(0).newValue().get("correlationId"));
        assertEquals(actorId.toString(), audit.events.get(0).newValue().get("actingUserId"));
    }

    @Test
    void t03r_closes_only_affected_product_lines_and_audits_per_closed_entry() {
        DailyPriorityRepository repo = mock(DailyPriorityRepository.class);
        RecordingAuditService audit = new RecordingAuditService();
        DailyPriorityAutoCloseService service = new DailyPriorityAutoCloseService(repo, audit, FIXED_CLOCK);

        UUID scId = UUID.randomUUID();
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();

        when(repo.autoCloseActiveByProductIds(
                eq(List.of(p1, p2)), eq("MATERIAL_REVOKED"), eq(AuditService.SYSTEM_ACTOR_ID), eq(FIXED_NOW)))
                .thenReturn(List.of(closedEntry(scId, p1, "MATERIAL_REVOKED")));

        int count = service.closeForMaterialRevoke(List.of(p1, p2), actorId, "corr-456");
        assertEquals(1, count);
        assertEquals(1, audit.events.size());
        assertEquals("MATERIAL_REVOKED", audit.events.getFirst().reason());
        assertEquals(p1.toString(), audit.events.getFirst().newValue().get("scProductId"));
    }

    @Test
    void empty_close_writes_no_audit_rows() {
        DailyPriorityRepository repo = mock(DailyPriorityRepository.class);
        RecordingAuditService audit = new RecordingAuditService();
        DailyPriorityAutoCloseService service = new DailyPriorityAutoCloseService(repo, audit, FIXED_CLOCK);

        UUID scId = UUID.randomUUID();
        when(repo.autoCloseActiveBySizeCard(any(), any(), any(), any())).thenReturn(List.of());
        when(repo.autoCloseActiveByProductIds(any(), any(), any(), any())).thenReturn(List.of());

        assertEquals(0, service.closeForSizeCardCancel(scId, UUID.randomUUID(), null));
        assertEquals(0, service.closeForMaterialRevoke(List.of(UUID.randomUUID()), UUID.randomUUID(), null));
        assertEquals(0, service.closeForMaterialRevoke(List.of(), UUID.randomUUID(), null));
        assertEquals(0, audit.events.size());
    }

    @Test
    void port_and_callers_share_mandatory_transactional_boundary() throws NoSuchMethodException {
        Method scCancel = SizeCardService.class.getMethod("cancel", UUID.class, CancelRecordRequest.class);
        Transactional scTx = scCancel.getAnnotation(Transactional.class);
        assertNotNull(scTx, "SizeCardService.cancel must be @Transactional");

        Method revoke = MaterialStatusService.class.getMethod(
                "revokeManualOverride", UUID.class, UUID.class, MaterialReasonRequest.class, String.class);
        Transactional revokeTx = revoke.getAnnotation(Transactional.class);
        assertNotNull(revokeTx, "MaterialStatusService.revokeManualOverride must be @Transactional");

        Method portCancel = DailyPriorityAutoCloseService.class.getMethod(
                "closeForSizeCardCancel", UUID.class, UUID.class, String.class);
        Transactional portCancelTx = portCancel.getAnnotation(Transactional.class);
        assertNotNull(portCancelTx);
        assertEquals(Propagation.MANDATORY, portCancelTx.propagation());

        Method portRevoke = DailyPriorityAutoCloseService.class.getMethod(
                "closeForMaterialRevoke", List.class, UUID.class, String.class);
        Transactional portRevokeTx = portRevoke.getAnnotation(Transactional.class);
        assertNotNull(portRevokeTx);
        assertEquals(Propagation.MANDATORY, portRevokeTx.propagation());
    }

    private static DailyPriorityEntry closedEntry(UUID scId, UUID scProductId, String reason) {
        return new DailyPriorityEntry(
                UUID.randomUUID(),
                scId,
                scProductId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                LocalDate.of(2026, 12, 8),
                1,
                null,
                null,
                DailyPriorityStatus.AUTO_CLOSED,
                null,
                null,
                null,
                reason,
                FIXED_NOW,
                UUID.randomUUID(),
                AuditService.SYSTEM_ACTOR_ID,
                1L,
                FIXED_NOW,
                FIXED_NOW);
    }

    private static final class RecordingAuditService extends AuditService {
        final List<AuditEvent> events = new ArrayList<>();
        final List<UUID> actorIds = new ArrayList<>();
        final List<String> actorRoles = new ArrayList<>();

        RecordingAuditService() {
            super(null, null, null, new org.springframework.beans.factory.ObjectProvider<>() {
                @Override public Clock getObject() { return FIXED_CLOCK; }
                @Override public Clock getIfAvailable() { return FIXED_CLOCK; }
                @Override public Clock getIfUnique() { return FIXED_CLOCK; }
            });
        }

        @Override
        public void record(AuditEvent event, UUID actorId, String actorRole) {
            events.add(event);
            actorIds.add(actorId);
            actorRoles.add(actorRole);
        }
    }
}
