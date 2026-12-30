package com.velan.production.notification.internal.application;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.api.NotificationRepositoryPort;
import com.velan.production.notification.internal.api.NotificationSseService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

@Service
public class NotificationInboxService {

    private final NotificationRepositoryPort repository;
    private final Clock clock;
    private final NotificationSseService sseService;

    public NotificationInboxService(NotificationRepositoryPort repository, Clock clock) {
        this(repository, clock, null);
    }

    public NotificationInboxService(
            NotificationRepositoryPort repository,
            Clock clock,
            NotificationSseService sseService) {
        this.repository = repository;
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.sseService = sseService;
    }

    @Autowired
    public NotificationInboxService(
            NotificationRepositoryPort repository,
            ObjectProvider<Clock> clockProvider,
            ObjectProvider<NotificationSseService> sseServiceProvider) {
        this(
                repository,
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC(),
                sseServiceProvider != null ? sseServiceProvider.getIfAvailable() : null);
    }

    @Transactional(readOnly = true)
    public NotificationRepositoryPort.InboxPage list(
            UUID userId,
            int page,
            int size,
            Boolean unreadOnly,
            NotificationPriority priority,
            NotificationEventType eventType) {
        int safeSize = size <= 0 ? 20 : Math.min(size, 100);
        return repository.listInbox(userId, Math.max(0, page), safeSize, unreadOnly, priority, eventType);
    }

    @Transactional(readOnly = true)
    public long unreadCount(UUID userId) {
        return repository.countUnread(userId);
    }

    @Transactional
    public int markRead(UUID userId, UUID notificationId) {
        int updated = repository.markRead(userId, notificationId, clock.instant());
        if (updated > 0) {
            NotificationSseService.signalUnreadChangedAfterCommit(sseService, List.of(userId));
        }
        return updated;
    }

    @Transactional
    public int markAllRead(UUID userId) {
        int updated = repository.markAllRead(userId, clock.instant());
        if (updated > 0) {
            NotificationSseService.signalUnreadChangedAfterCommit(sseService, List.of(userId));
        }
        return updated;
    }

    @Transactional
    public int dismiss(UUID userId, UUID notificationId) {
        int updated = repository.dismiss(userId, notificationId, clock.instant());
        if (updated > 0) {
            NotificationSseService.signalUnreadChangedAfterCommit(sseService, List.of(userId));
        }
        return updated;
    }

    @Transactional
    public int dismissBatch(UUID userId, List<UUID> notificationIds) {
        if (notificationIds == null || notificationIds.isEmpty()) {
            return 0;
        }
        int updated = repository.dismissBatch(userId, notificationIds, clock.instant());
        if (updated > 0) {
            NotificationSseService.signalUnreadChangedAfterCommit(sseService, List.of(userId));
        }
        return updated;
    }

    @Transactional
    public int markReadBatch(UUID userId, List<UUID> notificationIds) {
        if (notificationIds == null || notificationIds.isEmpty()) {
            return 0;
        }
        int updated = repository.markReadBatch(userId, notificationIds, clock.instant());
        if (updated > 0) {
            NotificationSseService.signalUnreadChangedAfterCommit(sseService, List.of(userId));
        }
        return updated;
    }
}
