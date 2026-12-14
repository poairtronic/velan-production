package com.velan.production.notification.internal.application;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.api.NotificationRepositoryPort;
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

    public NotificationInboxService(NotificationRepositoryPort repository, Clock clock) {
        this.repository = repository;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Autowired
    public NotificationInboxService(NotificationRepositoryPort repository, ObjectProvider<Clock> clockProvider) {
        this(repository, clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC());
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
        return repository.markRead(userId, notificationId, clock.instant());
    }

    @Transactional
    public int markAllRead(UUID userId) {
        return repository.markAllRead(userId, clock.instant());
    }

    @Transactional
    public int dismiss(UUID userId, UUID notificationId) {
        return repository.dismiss(userId, notificationId, clock.instant());
    }

    @Transactional
    public int dismissBatch(UUID userId, List<UUID> notificationIds) {
        if (notificationIds == null || notificationIds.isEmpty()) {
            return 0;
        }
        return repository.dismissBatch(userId, notificationIds, clock.instant());
    }

    @Transactional
    public int markReadBatch(UUID userId, List<UUID> notificationIds) {
        if (notificationIds == null || notificationIds.isEmpty()) {
            return 0;
        }
        return repository.markReadBatch(userId, notificationIds, clock.instant());
    }
}
