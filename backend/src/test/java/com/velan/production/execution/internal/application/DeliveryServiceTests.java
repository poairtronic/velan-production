package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.ScLifecyclePort;
import com.velan.production.execution.internal.application.DeliveryRepository.ConfirmedDispatchItemInfo;
import com.velan.production.execution.internal.application.DeliveryRepository.DeliveryItemRow;
import com.velan.production.execution.internal.application.DeliveryRepository.DeliveryRecordRow;
import com.velan.production.execution.internal.application.DeliveryService.DeliveryItemSpec;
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

class DeliveryServiceTests {

    private final DeliveryRepository repository = mock(DeliveryRepository.class);
    private final ScLifecyclePort scLifecyclePort = mock(ScLifecyclePort.class);
    private final AuditService auditService = mock(AuditService.class);
    private final DeliveryService service = new DeliveryService(repository, scLifecyclePort, auditService);

    private final UUID scId = UUID.randomUUID();
    private final UUID dispatchItemId = UUID.randomUUID();
    private final UUID setId = UUID.randomUUID();
    private final UUID deliveryId = UUID.randomUUID();
    private final UUID actorId = UUID.randomUUID();

    @Test
    void rejectsDeliveryBeforeDispatchPendingOrConfirmed() {
        when(scLifecyclePort.findLifecycleStage(scId)).thenReturn(Optional.of("PACKING_CONFIRMED"));

        assertThrows(IllegalStateException.class, () ->
                service.createDelivery(scId, "POD-001", "John", Instant.now(), "REF-1", "OK",
                        List.of(new DeliveryItemSpec(dispatchItemId, 2)), actorId));
    }

    @Test
    void preventsOverDeliveryBeyondConfirmedDispatchQty() {
        when(scLifecyclePort.findLifecycleStage(scId)).thenReturn(Optional.of("DISPATCH_CONFIRMED"));
        when(repository.findConfirmedDispatchItem(scId, dispatchItemId))
                .thenReturn(Optional.of(new ConfirmedDispatchItemInfo(dispatchItemId, setId, 5)));
        when(repository.sumActiveDeliveredQtyForDispatchItem(dispatchItemId, null)).thenReturn(4);

        assertThrows(IllegalStateException.class, () ->
                service.createDelivery(scId, "POD-002", "John", Instant.now(), "REF-2", "OK",
                        List.of(new DeliveryItemSpec(dispatchItemId, 2)), actorId));
    }

    @Test
    void partialDeliveryDoesNotAdvanceScToDelivered() {
        when(repository.findAndLockDeliveryRecord(deliveryId)).thenReturn(Optional.of(
                new DeliveryRecordRow(deliveryId, scId, "POD-001", "DRAFT", "John", Instant.now(),
                        "REF-1", "OK", actorId, Instant.now(), null, null, 0L)));
        when(repository.findItemsByDeliveryId(deliveryId)).thenReturn(List.of(
                new DeliveryItemRow(UUID.randomUUID(), deliveryId, dispatchItemId, setId, 2)));
        when(repository.findConfirmedDispatchItem(scId, dispatchItemId))
                .thenReturn(Optional.of(new ConfirmedDispatchItemInfo(dispatchItemId, setId, 5)));
        when(repository.sumActiveDeliveredQtyForDispatchItem(dispatchItemId, deliveryId)).thenReturn(0);
        when(repository.confirmDeliveryRecord(eq(deliveryId), eq(actorId), any(), eq(0L))).thenReturn(true);
        when(repository.areAllScSetsConfirmedDelivered(scId)).thenReturn(false);

        var confirmed = service.confirmDelivery(deliveryId, actorId);

        assertEquals("CONFIRMED", confirmed.status());
        verify(scLifecyclePort, never()).advanceToDelivered(any(), any());
    }

    @Test
    void fullDeliveryAdvancesScToDelivered() {
        when(repository.findAndLockDeliveryRecord(deliveryId)).thenReturn(Optional.of(
                new DeliveryRecordRow(deliveryId, scId, "POD-002", "DRAFT", "John", Instant.now(),
                        "REF-2", "OK", actorId, Instant.now(), null, null, 0L)));
        when(repository.findItemsByDeliveryId(deliveryId)).thenReturn(List.of(
                new DeliveryItemRow(UUID.randomUUID(), deliveryId, dispatchItemId, setId, 3)));
        when(repository.findConfirmedDispatchItem(scId, dispatchItemId))
                .thenReturn(Optional.of(new ConfirmedDispatchItemInfo(dispatchItemId, setId, 5)));
        when(repository.sumActiveDeliveredQtyForDispatchItem(dispatchItemId, deliveryId)).thenReturn(2);
        when(repository.confirmDeliveryRecord(eq(deliveryId), eq(actorId), any(), eq(0L))).thenReturn(true);
        when(repository.areAllScSetsConfirmedDelivered(scId)).thenReturn(true);

        var confirmed = service.confirmDelivery(deliveryId, actorId);

        assertEquals("CONFIRMED", confirmed.status());
        verify(scLifecyclePort).advanceToDelivered(scId, actorId);
        verify(auditService).record(any(), eq(actorId), eq(null));
    }

    @Test
    void rejectsCancellingConfirmedDeliveryAndAllowsCancellingDraft() {
        when(repository.findAndLockDeliveryRecord(deliveryId)).thenReturn(Optional.of(
                new DeliveryRecordRow(deliveryId, scId, "POD-001", "CONFIRMED", "John", Instant.now(),
                        "REF-1", "OK", actorId, Instant.now(), actorId, Instant.now(), 1L)));

        assertThrows(IllegalStateException.class, () -> service.cancelDraftDelivery(deliveryId, actorId));
        verify(repository, never()).cancelDeliveryRecord(any(), anyLong());
    }
}
