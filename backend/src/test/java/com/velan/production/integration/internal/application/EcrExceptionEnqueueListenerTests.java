package com.velan.production.integration.internal.application;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.velan.production.integration.api.EcrOutboxEnqueuePort;
import com.velan.production.integration.api.EcrOutboxEnqueuePort.EnqueueResult;
import com.velan.production.quality.api.ExtraProcessExecutedEvent;
import com.velan.production.quality.api.RejectAndRestartExecutedEvent;
import com.velan.production.quality.api.ReturnExecutedEvent;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EcrExceptionEnqueueListenerTests {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");

    @Test
    void listenerHandlesExtraProcessExecutedEvent() {
        EcrOutboxEnqueuePort port = mock(EcrOutboxEnqueuePort.class);
        UUID exc1 = UUID.randomUUID();
        UUID exc2 = UUID.randomUUID();
        when(port.enqueue(List.of(exc1, exc2))).thenReturn(new EnqueueResult(2, 0, 0, 0));

        EcrExceptionEnqueueListener listener = new EcrExceptionEnqueueListener(port);
        listener.onExtraProcessExecuted(
                new ExtraProcessExecutedEvent(List.of(exc1, exc2), UUID.randomUUID(), UUID.randomUUID(), NOW));

        verify(port).enqueue(List.of(exc1, exc2));
    }

    @Test
    void listenerHandlesReturnExecutedEvent() {
        EcrOutboxEnqueuePort port = mock(EcrOutboxEnqueuePort.class);
        UUID exc1 = UUID.randomUUID();
        when(port.enqueue(List.of(exc1))).thenReturn(new EnqueueResult(1, 0, 0, 0));

        EcrExceptionEnqueueListener listener = new EcrExceptionEnqueueListener(port);
        listener.onReturnExecuted(
                new ReturnExecutedEvent(List.of(exc1), null, UUID.randomUUID(), NOW));

        verify(port).enqueue(List.of(exc1));
    }

    @Test
    void listenerHandlesRejectAndRestartExecutedEvent() {
        EcrOutboxEnqueuePort port = mock(EcrOutboxEnqueuePort.class);
        UUID excId = UUID.randomUUID();
        when(port.enqueue(List.of(excId))).thenReturn(new EnqueueResult(1, 0, 0, 0));

        EcrExceptionEnqueueListener listener = new EcrExceptionEnqueueListener(port);
        listener.onRejectAndRestartExecuted(new RejectAndRestartExecutedEvent(
                excId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), NOW));

        verify(port).enqueue(List.of(excId));
    }

    @Test
    void listenerFailureIsLoggedAndDoesNotThrowToCaller() {
        EcrOutboxEnqueuePort port = mock(EcrOutboxEnqueuePort.class);
        UUID excId = UUID.randomUUID();
        when(port.enqueue(List.of(excId))).thenThrow(new RuntimeException("DB connection lost"));

        EcrExceptionEnqueueListener listener = new EcrExceptionEnqueueListener(port);
        assertDoesNotThrow(() -> listener.onReturnExecuted(
                new ReturnExecutedEvent(List.of(excId), null, UUID.randomUUID(), NOW)));
    }
}
