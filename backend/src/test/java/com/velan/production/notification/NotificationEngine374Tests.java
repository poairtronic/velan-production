package com.velan.production.notification;

import tools.jackson.databind.json.JsonMapper;
import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.api.EmailOutboxEnqueuePort;
import com.velan.production.notification.api.NotificationProducerPort;
import com.velan.production.notification.api.NotificationProperties;
import com.velan.production.notification.api.NotificationRecipientResolverPort;
import com.velan.production.notification.api.NotificationRepositoryPort;
import com.velan.production.notification.internal.api.NotificationSseService;
import com.velan.production.notification.internal.application.NotificationInboxService;
import com.velan.production.notification.internal.application.NotificationRetentionJob;
import com.velan.production.notification.internal.infrastructure.PersistentNotificationProducerAdapter;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationEngine374Tests {

    private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void persistentAdapterSkipsInsertWhenNoRecipients() {
        NotificationRecipientResolverPort resolver = mock(NotificationRecipientResolverPort.class);
        NotificationRepositoryPort repo = mock(NotificationRepositoryPort.class);
        when(resolver.resolveRecipients(any(), any())).thenReturn(Set.of());

        PersistentNotificationProducerAdapter adapter = new PersistentNotificationProducerAdapter(
                resolver, repo, NotificationProperties.defaults(), JsonMapper.builder().build(), FIXED_CLOCK);

        adapter.publish(new NotificationProducerPort.NotificationCommand(
                NotificationEventType.SC_DELIVERED,
                NotificationPriority.NORMAL,
                "Title",
                "Body",
                "SIZE_CARD",
                UUID.randomUUID(),
                "SC_DELIVERED:1",
                Map.of(),
                NotificationRecipientResolverPort.RecipientScope.global()));

        verify(repo, never()).insertNotificationReturningInsertedRecipients(any(), any());
    }

    @Test
    void persistentAdapterSets30DayExpiryAndInsertsOnce() {
        NotificationRecipientResolverPort resolver = mock(NotificationRecipientResolverPort.class);
        NotificationRepositoryPort repo = mock(NotificationRepositoryPort.class);
        NotificationSseService sse = mock(NotificationSseService.class);
        EmailOutboxEnqueuePort email = mock(EmailOutboxEnqueuePort.class);
        UUID userId = UUID.randomUUID();
        when(resolver.resolveRecipients(any(), any())).thenReturn(Set.of(userId));
        when(repo.insertNotificationReturningInsertedRecipients(any(), any())).thenReturn(List.of(userId));

        PersistentNotificationProducerAdapter adapter = new PersistentNotificationProducerAdapter(
                resolver, repo, NotificationProperties.defaults(), JsonMapper.builder().build(), FIXED_CLOCK, email, sse);

        adapter.publish(new NotificationProducerPort.NotificationCommand(
                NotificationEventType.MATERIAL_READY,
                NotificationPriority.NORMAL,
                "Title",
                "Body",
                "SIZE_CARD",
                UUID.randomUUID(),
                "MATERIAL_READY:1",
                Map.of("count", 5),
                NotificationRecipientResolverPort.RecipientScope.global()));

        verify(repo).insertNotificationReturningInsertedRecipients(
                org.mockito.ArgumentMatchers.argThat(r -> r.expiresAt().equals(NOW.plus(30, ChronoUnit.DAYS))),
                eq(List.of(userId)));
        verify(email).enqueueForNotification(any(), eq(List.of(userId)));
        verify(sse).signalUnreadChanged(userId);
    }

    @Test
    void persistentAdapterSkipsEmailAndSseOnDedupeReplay() {
        NotificationRecipientResolverPort resolver = mock(NotificationRecipientResolverPort.class);
        NotificationRepositoryPort repo = mock(NotificationRepositoryPort.class);
        NotificationSseService sse = mock(NotificationSseService.class);
        EmailOutboxEnqueuePort email = mock(EmailOutboxEnqueuePort.class);
        UUID userId = UUID.randomUUID();
        when(resolver.resolveRecipients(any(), any())).thenReturn(Set.of(userId));
        when(repo.insertNotificationReturningInsertedRecipients(any(), any())).thenReturn(List.of());

        PersistentNotificationProducerAdapter adapter = new PersistentNotificationProducerAdapter(
                resolver, repo, NotificationProperties.defaults(), JsonMapper.builder().build(), FIXED_CLOCK, email, sse);

        adapter.publish(new NotificationProducerPort.NotificationCommand(
                NotificationEventType.MATERIAL_READY,
                NotificationPriority.NORMAL,
                "Title",
                "Body",
                "SIZE_CARD",
                UUID.randomUUID(),
                "MATERIAL_READY:dup",
                Map.of(),
                NotificationRecipientResolverPort.RecipientScope.global()));

        verify(email, never()).enqueueForNotification(any(), any());
        verify(sse, never()).signalUnreadChanged(any());
    }

    @Test
    void inboxServiceDelegatesUnreadMarkReadAndDismissAndSignalsSseOnlyWhenUpdated() {
        NotificationRepositoryPort repo = mock(NotificationRepositoryPort.class);
        NotificationSseService sse = mock(NotificationSseService.class);
        UUID userId = UUID.randomUUID();
        UUID notifId = UUID.randomUUID();
        UUID missingId = UUID.randomUUID();
        when(repo.countUnread(userId)).thenReturn(3L);
        when(repo.markRead(userId, notifId, NOW)).thenReturn(1);
        when(repo.markRead(userId, missingId, NOW)).thenReturn(0);
        when(repo.markAllRead(userId, NOW)).thenReturn(3);
        when(repo.dismiss(userId, notifId, NOW)).thenReturn(1);
        when(repo.dismissBatch(userId, List.of(notifId), NOW)).thenReturn(1);
        when(repo.markReadBatch(userId, List.of(notifId), NOW)).thenReturn(1);

        NotificationInboxService inbox = new NotificationInboxService(repo, FIXED_CLOCK, sse);
        assertEquals(3L, inbox.unreadCount(userId));
        assertEquals(1, inbox.markRead(userId, notifId));
        assertEquals(0, inbox.markRead(userId, missingId));
        assertEquals(3, inbox.markAllRead(userId));
        assertEquals(1, inbox.dismiss(userId, notifId));
        assertEquals(1, inbox.dismissBatch(userId, List.of(notifId)));
        assertEquals(1, inbox.markReadBatch(userId, List.of(notifId)));
        verify(sse, org.mockito.Mockito.times(5)).signalUnreadChanged(userId);
    }

    @Test
    void retentionJobDeletesExpiredUsingFixedClock() {
        NotificationRepositoryPort repo = mock(NotificationRepositoryPort.class);
        when(repo.deleteExpired(NOW)).thenReturn(12);

        NotificationRetentionJob job = new NotificationRetentionJob(repo, NotificationProperties.defaults(), FIXED_CLOCK);
        job.cleanupExpired();
        verify(repo).deleteExpired(NOW);
    }

    @Test
    void adapterUsesHighestPriorityOfMixedEnabledRules() {
        NotificationRecipientResolverPort resolver = mock(NotificationRecipientResolverPort.class);
        NotificationRepositoryPort repo = mock(NotificationRepositoryPort.class);
        UUID userId = UUID.randomUUID();
        when(resolver.resolveRecipients(any(), any())).thenReturn(Set.of(userId));
        when(repo.findEnabledRulePriorities(NotificationEventType.VENDOR_DC_ATTENTION))
                .thenReturn(List.of(NotificationPriority.NORMAL, NotificationPriority.CRITICAL));

        PersistentNotificationProducerAdapter adapter = new PersistentNotificationProducerAdapter(
                resolver, repo, NotificationProperties.defaults(), JsonMapper.builder().build(), FIXED_CLOCK);
        adapter.publish(new NotificationProducerPort.NotificationCommand(
                NotificationEventType.VENDOR_DC_ATTENTION,
                NotificationPriority.NORMAL,
                "Title",
                "Body",
                "VENDOR_DC",
                UUID.randomUUID(),
                "VENDOR_DC_ATTENTION:1",
                Map.of(),
                NotificationRecipientResolverPort.RecipientScope.global()));

        verify(repo).insertNotificationReturningInsertedRecipients(
                org.mockito.ArgumentMatchers.argThat(r -> r.priority() == NotificationPriority.CRITICAL),
                eq(List.of(userId)));
    }

    @Test
    void adapterFallsBackToEventPriorityWhenNoRulePriority() {
        NotificationRecipientResolverPort resolver = mock(NotificationRecipientResolverPort.class);
        NotificationRepositoryPort repo = mock(NotificationRepositoryPort.class);
        UUID userId = UUID.randomUUID();
        when(resolver.resolveRecipients(any(), any())).thenReturn(Set.of(userId));
        when(repo.findEnabledRulePriorities(NotificationEventType.SC_DELIVERED)).thenReturn(List.of());

        PersistentNotificationProducerAdapter adapter = new PersistentNotificationProducerAdapter(
                resolver, repo, NotificationProperties.defaults(), JsonMapper.builder().build(), FIXED_CLOCK);
        adapter.publish(new NotificationProducerPort.NotificationCommand(
                NotificationEventType.SC_DELIVERED,
                NotificationPriority.HIGH,
                "Title",
                "Body",
                "SIZE_CARD",
                UUID.randomUUID(),
                "SC_DELIVERED:1",
                Map.of(),
                NotificationRecipientResolverPort.RecipientScope.global()));

        verify(repo).insertNotificationReturningInsertedRecipients(
                org.mockito.ArgumentMatchers.argThat(r -> r.priority() == NotificationPriority.HIGH),
                eq(List.of(userId)));
    }
}
