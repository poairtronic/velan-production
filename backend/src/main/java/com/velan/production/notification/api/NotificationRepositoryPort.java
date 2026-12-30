package com.velan.production.notification.api;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface NotificationRepositoryPort {

    List<NotificationPriority> findEnabledRulePriorities(NotificationEventType eventType);

    UUID insertNotification(NotificationRecord notification, List<UUID> recipientUserIds);

    /**
     * Inserts the notification and only non-duplicate recipient rows.
     * Implementations must avoid leaving orphaned {@code notifications} rows when every
     * recipient is skipped by deduplication, and return only the user IDs actually inserted.
     */
    default List<UUID> insertNotificationReturningInsertedRecipients(
            NotificationRecord notification,
            List<UUID> recipientUserIds) {
        UUID insertedId = insertNotification(notification, recipientUserIds);
        return insertedId != null && recipientUserIds != null ? recipientUserIds : List.of();
    }

    InboxPage listInbox(
            UUID userId,
            int page,
            int size,
            Boolean unreadOnly,
            NotificationPriority priority,
            NotificationEventType eventType);

    long countUnread(UUID userId);

    int markRead(UUID userId, UUID notificationId, Instant readAt);

    int markReadBatch(UUID userId, List<UUID> notificationIds, Instant readAt);

    int markAllRead(UUID userId, Instant readAt);

    int dismiss(UUID userId, UUID notificationId, Instant dismissedAt);

    int dismissBatch(UUID userId, List<UUID> notificationIds, Instant dismissedAt);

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

    record InboxItem(
            UUID id,
            NotificationEventType eventType,
            NotificationPriority priority,
            String title,
            String body,
            String linkType,
            UUID linkTargetId,
            String metadataJson,
            boolean isRead,
            Instant readAt,
            Instant createdAt
    ) {
    }

    record InboxPage(
            List<InboxItem> items,
            long totalElements,
            int page,
            int size
    ) {
    }
}
