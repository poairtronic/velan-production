package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.ScLifecyclePort;
import com.velan.production.execution.internal.application.DispatchRepository.ConfirmedPackingItemInfo;
import com.velan.production.execution.internal.application.DispatchRepository.DispatchItemRow;
import com.velan.production.execution.internal.application.DispatchRepository.DispatchRecordRow;
import com.velan.production.execution.internal.application.DispatchService.DispatchItemSpec;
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

class DispatchServiceTests {

    private final DispatchRepository repository = mock(DispatchRepository.class);
    private final ScLifecyclePort scLifecyclePort = mock(ScLifecyclePort.class);
    private final AuditService auditService = mock(AuditService.class);
    private final DispatchService service = new DispatchService(repository, scLifecyclePort, auditService);

    private final UUID scId = UUID.randomUUID();
    private final UUID packingItemId = UUID.randomUUID();
    private final UUID setId = UUID.randomUUID();
    private final UUID dispatchId = UUID.randomUUID();
    private final UUID actorId = UUID.randomUUID();

    @Test
    void rejectsDispatchBeforePackingConfirmed() {
        when(scLifecyclePort.findLifecycleStage(scId)).thenReturn(Optional.of("FINAL_QC_PASSED"));

        assertThrows(IllegalStateException.class, () ->
                service.createDispatch(scId, "DC-001", "Trans", "TN-01", "Addr",
                        Instant.now(), "LR-1", List.of(new DispatchItemSpec(packingItemId, 2)), actorId));
    }

    @Test
    void preventsOverDispatchBeyondConfirmedPackingQty() {
        when(scLifecyclePort.findLifecycleStage(scId)).thenReturn(Optional.of("PACKING_CONFIRMED"));
        when(repository.findConfirmedPackingItem(scId, packingItemId))
                .thenReturn(Optional.of(new ConfirmedPackingItemInfo(packingItemId, setId, 5)));
        when(repository.sumActiveDispatchedQtyForPackingItem(packingItemId, null)).thenReturn(4);

        assertThrows(IllegalStateException.class, () ->
                service.createDispatch(scId, "DC-002", "Trans", "TN-01", "Addr",
                        Instant.now(), "LR-2", List.of(new DispatchItemSpec(packingItemId, 2)), actorId));
    }

    @Test
    void partialDispatchAdvancesScToDispatchPending() {
        when(repository.findAndLockDispatchRecord(dispatchId)).thenReturn(Optional.of(
                new DispatchRecordRow(dispatchId, scId, "DC-001", "DRAFT", "Trans", "TN-01",
                        "Addr", Instant.now(), "LR-1", actorId, Instant.now(), null, null, 0L)));
        when(repository.findItemsByDispatchId(dispatchId)).thenReturn(List.of(
                new DispatchItemRow(UUID.randomUUID(), dispatchId, packingItemId, setId, 2)));
        when(repository.findConfirmedPackingItem(scId, packingItemId))
                .thenReturn(Optional.of(new ConfirmedPackingItemInfo(packingItemId, setId, 5)));
        when(repository.sumActiveDispatchedQtyForPackingItem(packingItemId, dispatchId)).thenReturn(0);
        when(repository.confirmDispatchRecord(eq(dispatchId), eq(actorId), any(), eq(0L))).thenReturn(true);
        when(repository.areAllScSetsConfirmedDispatched(scId)).thenReturn(false);

        var confirmed = service.confirmDispatch(dispatchId, actorId);

        assertEquals("CONFIRMED", confirmed.status());
        verify(scLifecyclePort).advanceToDispatchPending(scId, actorId);
        verify(scLifecyclePort, never()).advanceToDispatchConfirmed(any(), any());
    }

    @Test
    void fullDispatchAdvancesScToDispatchConfirmed() {
        when(repository.findAndLockDispatchRecord(dispatchId)).thenReturn(Optional.of(
                new DispatchRecordRow(dispatchId, scId, "DC-002", "DRAFT", "Trans", "TN-01",
                        "Addr", Instant.now(), "LR-2", actorId, Instant.now(), null, null, 0L)));
        when(repository.findItemsByDispatchId(dispatchId)).thenReturn(List.of(
                new DispatchItemRow(UUID.randomUUID(), dispatchId, packingItemId, setId, 3)));
        when(repository.findConfirmedPackingItem(scId, packingItemId))
                .thenReturn(Optional.of(new ConfirmedPackingItemInfo(packingItemId, setId, 5)));
        when(repository.sumActiveDispatchedQtyForPackingItem(packingItemId, dispatchId)).thenReturn(2);
        when(repository.confirmDispatchRecord(eq(dispatchId), eq(actorId), any(), eq(0L))).thenReturn(true);
        when(repository.areAllScSetsConfirmedDispatched(scId)).thenReturn(true);

        var confirmed = service.confirmDispatch(dispatchId, actorId);

        assertEquals("CONFIRMED", confirmed.status());
        verify(scLifecyclePort).advanceToDispatchConfirmed(scId, actorId);
        verify(auditService).record(any(), eq(actorId), eq(null));
    }

    @Test
    void rejectsDuplicateConfirmationOfAlreadyConfirmedDispatch() {
        when(repository.findAndLockDispatchRecord(dispatchId)).thenReturn(Optional.of(
                new DispatchRecordRow(dispatchId, scId, "DC-001", "CONFIRMED", "Trans", "TN-01",
                        "Addr", Instant.now(), "LR-1", actorId, Instant.now(), actorId, Instant.now(), 1L)));

        assertThrows(IllegalStateException.class, () -> service.confirmDispatch(dispatchId, actorId));
        verify(repository, never()).confirmDispatchRecord(any(), any(), any(), anyLong());
    }
}
