package com.velan.production.notification;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.api.NotificationRepositoryPort;
import com.velan.production.notification.internal.application.NotificationInboxService;
import com.velan.production.notification.internal.application.NotificationModuleMap;
import com.velan.production.notification.internal.application.NotificationPriorityResolver;
import com.velan.production.shared.security.domain.AppModule;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationEngine374dTests {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-12T10:00:00Z"), ZoneOffset.UTC);

    @Test
    void everyEventTypeHasAMappedAppModule() {
        for (NotificationEventType eventType : NotificationEventType.values()) {
            assertNotNull(NotificationModuleMap.moduleFor(eventType));
        }
        assertEquals(AppModule.EXECUTION, NotificationModuleMap.moduleFor(NotificationEventType.DAILY_PRIORITY_ASSIGNED));
    }

    @Test
    void mixedPrioritiesResolveToHighest() {
        NotificationPriority resolved = NotificationPriorityResolver.resolveHighest(
                List.of(NotificationPriority.NORMAL, NotificationPriority.CRITICAL, NotificationPriority.HIGH),
                NotificationPriority.NORMAL);
        assertEquals(NotificationPriority.CRITICAL, resolved);
    }

    @Test
    void singleRulePriorityIsUsed() {
        NotificationPriority resolved = NotificationPriorityResolver.resolveHighest(
                List.of(NotificationPriority.HIGH),
                NotificationPriority.NORMAL);
        assertEquals(NotificationPriority.HIGH, resolved);
    }

    @Test
    void noRulePrioritiesFallsBackToEventPriority() {
        NotificationPriority resolved = NotificationPriorityResolver.resolveHighest(
                List.of(),
                NotificationPriority.NORMAL);
        assertEquals(NotificationPriority.NORMAL, resolved);
    }

    @Test
    void inboxListEnforcesDefault20AndMax100PageSize() {
        NotificationRepositoryPort repo = mock(NotificationRepositoryPort.class);
        UUID userId = UUID.randomUUID();
        when(repo.listInbox(userId, 0, 20, null, null, null))
                .thenReturn(new NotificationRepositoryPort.InboxPage(List.of(), 0L, 0, 20));
        when(repo.listInbox(userId, 0, 100, true, NotificationPriority.HIGH, NotificationEventType.QC_PENDING_DISPOSITION))
                .thenReturn(new NotificationRepositoryPort.InboxPage(List.of(), 0L, 0, 100));

        NotificationInboxService inbox = new NotificationInboxService(repo, FIXED_CLOCK);
        inbox.list(userId, -1, 0, null, null, null);
        verify(repo).listInbox(userId, 0, 20, null, null, null);

        inbox.list(userId, 0, 500, true, NotificationPriority.HIGH, NotificationEventType.QC_PENDING_DISPOSITION);
        verify(repo).listInbox(userId, 0, 100, true, NotificationPriority.HIGH, NotificationEventType.QC_PENDING_DISPOSITION);
    }
}
