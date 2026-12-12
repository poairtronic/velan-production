package com.velan.production.notification.internal.infrastructure;

import com.velan.production.notification.api.NotificationRepositoryPort;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public class JdbcNotificationRepository implements NotificationRepositoryPort {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcNotificationRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public UUID insertNotification(NotificationRecord n, List<UUID> recipientUserIds) {
        if (recipientUserIds == null || recipientUserIds.isEmpty()) {
            return null;
        }
        jdbc.update("""
                INSERT INTO notifications (
                    id, event_type, priority, title, body, link_type, link_target_id,
                    dedupe_key, metadata_json, created_at, expires_at
                ) VALUES (
                    :id, :eventType, :priority, :title, :body, :linkType, :linkTargetId,
                    :dedupeKey, CAST(:metadataJson AS jsonb), :createdAt, :expiresAt
                )
                """, new MapSqlParameterSource()
                .addValue("id", n.id())
                .addValue("eventType", n.eventType().name())
                .addValue("priority", n.priority().name())
                .addValue("title", n.title())
                .addValue("body", n.body())
                .addValue("linkType", n.linkType())
                .addValue("linkTargetId", n.linkTargetId())
                .addValue("dedupeKey", n.dedupeKey())
                .addValue("metadataJson", n.metadataJson())
                .addValue("createdAt", Timestamp.from(n.createdAt()))
                .addValue("expiresAt", n.expiresAt() != null ? Timestamp.from(n.expiresAt()) : null));

        jdbc.update("""
                INSERT INTO notification_recipients (
                    id, notification_id, user_id, dedupe_key, is_read, is_dismissed, created_at
                )
                SELECT gen_random_uuid(), :notificationId, u_id, :dedupeKey, FALSE, FALSE, :createdAt
                FROM UNNEST(:userIds) AS u_id
                ON CONFLICT (user_id, dedupe_key) WHERE dedupe_key IS NOT NULL DO NOTHING
                """, new MapSqlParameterSource()
                .addValue("notificationId", n.id())
                .addValue("dedupeKey", n.dedupeKey())
                .addValue("createdAt", Timestamp.from(n.createdAt()))
                .addValue("userIds", recipientUserIds.toArray(new UUID[0])));

        return n.id();
    }

    @Override
    public long countUnread(UUID userId) {
        Long count = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM notification_recipients
                WHERE user_id = :userId AND is_dismissed = FALSE AND is_read = FALSE
                """, new MapSqlParameterSource("userId", userId), Long.class);
        return count != null ? count : 0L;
    }

    @Override
    public int markRead(UUID userId, UUID notificationId, Instant readAt) {
        return jdbc.update("""
                UPDATE notification_recipients
                SET is_read = TRUE, read_at = COALESCE(read_at, :readAt)
                WHERE user_id = :userId AND notification_id = :notificationId AND is_read = FALSE
                """, new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("notificationId", notificationId)
                .addValue("readAt", Timestamp.from(readAt)));
    }

    @Override
    public int markReadBatch(UUID userId, List<UUID> notificationIds, Instant readAt) {
        if (notificationIds == null || notificationIds.isEmpty()) {
            return 0;
        }
        return jdbc.update("""
                UPDATE notification_recipients
                SET is_read = TRUE, read_at = COALESCE(read_at, :readAt)
                WHERE user_id = :userId
                  AND notification_id = ANY(:notificationIds)
                  AND is_read = FALSE
                """, new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("notificationIds", notificationIds.toArray(new UUID[0]))
                .addValue("readAt", Timestamp.from(readAt)));
    }

    @Override
    public int markAllRead(UUID userId, Instant readAt) {
        return jdbc.update("""
                UPDATE notification_recipients
                SET is_read = TRUE, read_at = COALESCE(read_at, :readAt)
                WHERE user_id = :userId AND is_dismissed = FALSE AND is_read = FALSE
                """, new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("readAt", Timestamp.from(readAt)));
    }

    @Override
    public int dismiss(UUID userId, UUID notificationId, Instant dismissedAt) {
        return jdbc.update("""
                UPDATE notification_recipients
                SET is_dismissed = TRUE, dismissed_at = COALESCE(dismissed_at, :dismissedAt)
                WHERE user_id = :userId AND notification_id = :notificationId AND is_dismissed = FALSE
                """, new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("notificationId", notificationId)
                .addValue("dismissedAt", Timestamp.from(dismissedAt)));
    }

    @Override
    public int deleteExpired(Instant now) {
        return jdbc.update("""
                DELETE FROM notifications
                WHERE id IN (
                    SELECT id FROM notifications
                    WHERE expires_at IS NOT NULL AND expires_at < :now
                    LIMIT 1000
                )
                """, new MapSqlParameterSource("now", Timestamp.from(now)));
    }
}
