package com.velan.production.notification.internal.application;

import com.velan.production.notification.api.NotificationRepositoryPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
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
    public int markReadBatch(UUID userId, List<UUID> notificationIds) {
        if (notificationIds == null || notificationIds.isEmpty()) {
            return 0;
        }
        Instant now = clock.instant();
        int updated = 0;
        for (UUID id : notificationIds) {
            updated += repository.markRead(userId, id, now);
        }
        return updated;
    }
}
