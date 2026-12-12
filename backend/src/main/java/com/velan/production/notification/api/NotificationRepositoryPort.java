package com.velan.production.notification.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface NotificationRepositoryPort {

    UUID insertNotification(NotificationRecord notification, List<UUID> recipientUserIds);

    long countUnread(UUID userId);

    int markRead(UUID userId, UUID notificationId, Instant readAt);

    int markReadBatch(UUID userId, List<UUID> notificationIds, Instant readAt);

    int markAllRead(UUID userId, Instant readAt);

    int dismiss(UUID userId, UUID notificationId, Instant dismissedAt);

    int deleteExpired(Instant now);

    record NotificationRecord(
            UUID id,
            NotificationEventType eventType,
            NotificationPriority priority,
            String title,
            String body,
            String linkType,
            UUID linkTargetId,
            String dedupeKey,
            String metadataJson,
            Instant createdAt,
            Instant expiresAt
    ) {
    }
}
