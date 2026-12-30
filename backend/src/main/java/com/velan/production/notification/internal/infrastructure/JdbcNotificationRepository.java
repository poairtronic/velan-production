package com.velan.production.notification.internal.infrastructure;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.api.NotificationRepositoryPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public class JdbcNotificationRepository implements NotificationRepositoryPort {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcNotificationRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Autowired
    public JdbcNotificationRepository(ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider) {
        this(jdbcProvider != null ? jdbcProvider.getIfAvailable() : null);
    }

    @Override
    public List<NotificationPriority> findEnabledRulePriorities(NotificationEventType eventType) {
        return jdbc.query("""
                SELECT default_priority
                FROM notification_policy_rules
                WHERE event_type = :eventType AND enabled = TRUE
                """, new MapSqlParameterSource("eventType", eventType.name()),
                (rs, i) -> NotificationPriority.valueOf(rs.getString("default_priority")));
    }

    @Override
    public UUID insertNotification(NotificationRecord n, List<UUID> recipientUserIds) {
        List<UUID> inserted = insertNotificationReturningInsertedRecipients(n, recipientUserIds);
        return inserted.isEmpty() ? null : n.id();
    }

    @Override
    public List<UUID> insertNotificationReturningInsertedRecipients(
            NotificationRecord n,
            List<UUID> recipientUserIds) {
        if (recipientUserIds == null || recipientUserIds.isEmpty()) {
            return List.of();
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
                .addValue("linkType", n.linkType(), Types.VARCHAR)
                .addValue("linkTargetId", n.linkTargetId(), Types.OTHER)
                .addValue("dedupeKey", n.dedupeKey(), Types.VARCHAR)
                .addValue("metadataJson", n.metadataJson(), Types.VARCHAR)
                .addValue("createdAt", Timestamp.from(n.createdAt()))
                .addValue("expiresAt", n.expiresAt() != null ? Timestamp.from(n.expiresAt()) : null));

        List<UUID> insertedUserIds = jdbc.queryForList("""
                INSERT INTO notification_recipients (
                    id, notification_id, user_id, dedupe_key, is_read, is_dismissed, created_at
                )
                SELECT gen_random_uuid(), :notificationId, u_id, :dedupeKey, FALSE, FALSE, :createdAt
                FROM UNNEST(:userIds) AS u_id
                ON CONFLICT (user_id, dedupe_key) WHERE dedupe_key IS NOT NULL DO NOTHING
                RETURNING user_id
                """, new MapSqlParameterSource()
                .addValue("notificationId", n.id())
                .addValue("dedupeKey", n.dedupeKey(), Types.VARCHAR)
                .addValue("createdAt", Timestamp.from(n.createdAt()))
                .addValue("userIds", recipientUserIds.toArray(new UUID[0])), UUID.class);

        if (insertedUserIds.isEmpty()) {
            // Avoid leaving an orphaned notifications row when all recipients deduped.
            jdbc.update("DELETE FROM notifications WHERE id = :id",
                    new MapSqlParameterSource("id", n.id()));
            return List.of();
        }
        return insertedUserIds;
    }

    @Override
    public InboxPage listInbox(
            UUID userId,
            int page,
            int size,
            Boolean unreadOnly,
            NotificationPriority priority,
            NotificationEventType eventType) {
        int safePage = Math.max(0, page);
        int safeSize = size <= 0 ? 20 : Math.min(size, 100);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("unreadOnly", unreadOnly, Types.BOOLEAN)
                .addValue("priority", priority != null ? priority.name() : null, Types.VARCHAR)
                .addValue("eventType", eventType != null ? eventType.name() : null, Types.VARCHAR)
                .addValue("limit", safeSize)
                .addValue("offset", (long) safePage * safeSize);

        Long total = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM notification_recipients nr
                JOIN notifications n ON n.id = nr.notification_id
                WHERE nr.user_id = :userId
                  AND nr.is_dismissed = FALSE
                  AND (CAST(:unreadOnly AS boolean) IS NULL
                       OR (CAST(:unreadOnly AS boolean) = TRUE AND nr.is_read = FALSE)
                       OR (CAST(:unreadOnly AS boolean) = FALSE AND nr.is_read = TRUE))
                  AND (CAST(:priority AS varchar) IS NULL OR n.priority = CAST(:priority AS varchar))
                  AND (CAST(:eventType AS varchar) IS NULL OR n.event_type = CAST(:eventType AS varchar))
                """, params, Long.class);

        List<InboxItem> items = jdbc.query("""
                SELECT n.id, n.event_type, n.priority, n.title, n.body, n.link_type, n.link_target_id,
                       n.metadata_json::text AS metadata_json, nr.is_read, nr.read_at, nr.created_at
                FROM notification_recipients nr
                JOIN notifications n ON n.id = nr.notification_id
                WHERE nr.user_id = :userId
                  AND nr.is_dismissed = FALSE
                  AND (CAST(:unreadOnly AS boolean) IS NULL
                       OR (CAST(:unreadOnly AS boolean) = TRUE AND nr.is_read = FALSE)
                       OR (CAST(:unreadOnly AS boolean) = FALSE AND nr.is_read = TRUE))
                  AND (CAST(:priority AS varchar) IS NULL OR n.priority = CAST(:priority AS varchar))
                  AND (CAST(:eventType AS varchar) IS NULL OR n.event_type = CAST(:eventType AS varchar))
                ORDER BY nr.created_at DESC
                LIMIT :limit OFFSET :offset
                """, params, (rs, i) -> new InboxItem(
                rs.getObject("id", UUID.class),
                NotificationEventType.valueOf(rs.getString("event_type")),
                NotificationPriority.valueOf(rs.getString("priority")),
                rs.getString("title"),
                rs.getString("body"),
                rs.getString("link_type"),
                rs.getObject("link_target_id", UUID.class),
                rs.getString("metadata_json"),
                rs.getBoolean("is_read"),
                rs.getTimestamp("read_at") != null ? rs.getTimestamp("read_at").toInstant() : null,
                rs.getTimestamp("created_at").toInstant()));

        return new InboxPage(items, total != null ? total : 0L, safePage, safeSize);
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
    public int dismissBatch(UUID userId, List<UUID> notificationIds, Instant dismissedAt) {
        if (notificationIds == null || notificationIds.isEmpty()) {
            return 0;
        }
        return jdbc.update("""
                UPDATE notification_recipients
                SET is_dismissed = TRUE, dismissed_at = COALESCE(dismissed_at, :dismissedAt)
                WHERE user_id = :userId
                  AND notification_id = ANY(:notificationIds)
                  AND is_dismissed = FALSE
                """, new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("notificationIds", notificationIds.toArray(new UUID[0]))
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
