package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.ScLifecyclePort;
import com.velan.production.execution.internal.application.PackingRepository.PackingItemRow;
import com.velan.production.execution.internal.application.PackingRepository.PackingRecordRow;
import com.velan.production.execution.internal.application.PackingService.PackingItemSpec;
import com.velan.production.shared.audit.AuditService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PackingServiceTests {

    private final PackingRepository repository = mock(PackingRepository.class);
    private final ScLifecyclePort scLifecyclePort = mock(ScLifecyclePort.class);
    private final AuditService auditService = mock(AuditService.class);
    private final PackingService service = new PackingService(repository, scLifecyclePort, auditService);

    private final UUID scId = UUID.randomUUID();
    private final UUID setId = UUID.randomUUID();
    private final UUID packingId = UUID.randomUUID();
    private final UUID actorId = UUID.randomUUID();

    @Test
    void rejectsPackingBeforeFinalQcPassed() {
        when(scLifecyclePort.findLifecycleStage(scId)).thenReturn(Optional.of("PRODUCTION_COMPLETE"));

        assertThrows(IllegalStateException.class, () ->
                service.createPacking(scId, "PK-001", List.of(new PackingItemSpec(setId, 2)), actorId));
    }

    @Test
    void preventsOverPackingBeyondCompletedSetQty() {
        when(scLifecyclePort.findLifecycleStage(scId)).thenReturn(Optional.of("FINAL_QC_PASSED"));
        when(repository.findCompletedSetQty(scId, setId)).thenReturn(5);
        when(repository.sumActivePackedQtyForSet(setId, null)).thenReturn(3);

        assertThrows(IllegalStateException.class, () ->
                service.createPacking(scId, "PK-002", List.of(new PackingItemSpec(setId, 3)), actorId));
    }

    @Test
    void partialPackingConfirmationDoesNotAdvanceScLifecycle() {
        when(repository.findAndLockPackingRecord(packingId)).thenReturn(Optional.of(
                new PackingRecordRow(packingId, scId, "PK-001", "DRAFT", actorId, Instant.now(), null, null, 0L)));
        when(repository.findItemsByPackingId(packingId)).thenReturn(List.of(
                new PackingItemRow(UUID.randomUUID(), packingId, setId, 2)));
        when(repository.findCompletedSetQty(scId, setId)).thenReturn(5);
        when(repository.sumActivePackedQtyForSet(setId, packingId)).thenReturn(0);
        when(repository.confirmPackingRecord(eq(packingId), eq(actorId), any(), eq(0L))).thenReturn(true);
        when(repository.areAllScSetsConfirmedPacked(scId)).thenReturn(false);

        var confirmed = service.confirmPacking(packingId, actorId);

        assertEquals("CONFIRMED", confirmed.status());
        verify(scLifecyclePort, never()).advanceToPackingConfirmed(any(), any());
    }

    @Test
    void fullPackingConfirmationAdvancesScLifecycleToPackingConfirmed() {
        when(repository.findAndLockPackingRecord(packingId)).thenReturn(Optional.of(
                new PackingRecordRow(packingId, scId, "PK-002", "DRAFT", actorId, Instant.now(), null, null, 0L)));
        when(repository.findItemsByPackingId(packingId)).thenReturn(List.of(
                new PackingItemRow(UUID.randomUUID(), packingId, setId, 3)));
        when(repository.findCompletedSetQty(scId, setId)).thenReturn(5);
        when(repository.sumActivePackedQtyForSet(setId, packingId)).thenReturn(2);
        when(repository.confirmPackingRecord(eq(packingId), eq(actorId), any(), eq(0L))).thenReturn(true);
        when(repository.areAllScSetsConfirmedPacked(scId)).thenReturn(true);

        var confirmed = service.confirmPacking(packingId, actorId);

        assertEquals("CONFIRMED", confirmed.status());
        verify(scLifecyclePort).advanceToPackingConfirmed(scId, actorId);
        verify(auditService).record(any(), eq(actorId), eq(null));
    }

    @Test
    void rejectsDuplicateConfirmationOfAlreadyConfirmedPacking() {
        when(repository.findAndLockPackingRecord(packingId)).thenReturn(Optional.of(
                new PackingRecordRow(packingId, scId, "PK-001", "CONFIRMED", actorId, Instant.now(), actorId, Instant.now(), 1L)));

        assertThrows(IllegalStateException.class, () -> service.confirmPacking(packingId, actorId));
        verify(repository, never()).confirmPackingRecord(any(), any(), any(), anyLong());
    }
}
