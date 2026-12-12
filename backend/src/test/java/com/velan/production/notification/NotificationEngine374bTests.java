package com.velan.production.notification;

import com.velan.production.notification.api.NotificationRepositoryPort;
import com.velan.production.notification.internal.application.NotificationInboxService;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationEngine374bTests {

    private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void markReadBatchOf150ExecutesSingleRepositoryCall() {
        NotificationRepositoryPort repo = mock(NotificationRepositoryPort.class);
        UUID userId = UUID.randomUUID();
        List<UUID> ids = IntStream.range(0, 150).mapToObj(i -> UUID.randomUUID()).toList();
        when(repo.markReadBatch(userId, ids, NOW)).thenReturn(150);

        NotificationInboxService inbox = new NotificationInboxService(repo, FIXED_CLOCK);
        assertEquals(150, inbox.markReadBatch(userId, ids));
        verify(repo).markReadBatch(userId, ids, NOW);
    }

    @Test
    void markReadIsIdempotentWhenAlreadyRead() {
        NotificationRepositoryPort repo = mock(NotificationRepositoryPort.class);
        UUID userId = UUID.randomUUID();
        UUID notifId = UUID.randomUUID();
        when(repo.markRead(userId, notifId, NOW)).thenReturn(0);

        NotificationInboxService inbox = new NotificationInboxService(repo, FIXED_CLOCK);
        assertEquals(0, inbox.markRead(userId, notifId));
    }
}
