package com.velan.production.notification;

import com.velan.production.notification.api.NotificationRepositoryPort;
import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.internal.infrastructure.JdbcNotificationRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JdbcNotificationRepositoryTests {

    @Test
    @SuppressWarnings("unchecked")
    void listInboxBindsNullableFiltersWithExplicitSqlTypesForPostgres() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.queryForObject(any(String.class), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(0L);
        when(jdbc.query(any(String.class), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());

        JdbcNotificationRepository repo = new JdbcNotificationRepository(jdbc);
        repo.listInbox(UUID.randomUUID(), 0, 20, null, null, null);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> paramsCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).queryForObject(sqlCaptor.capture(), paramsCaptor.capture(), eq(Long.class));

        MapSqlParameterSource params = paramsCaptor.getValue();
        assertEquals(Types.BOOLEAN, params.getSqlType("unreadOnly"));
        assertEquals(Types.VARCHAR, params.getSqlType("priority"));
        assertEquals(Types.VARCHAR, params.getSqlType("eventType"));
        assertTrue(sqlCaptor.getValue().contains("CAST(:unreadOnly AS boolean)"));
        assertTrue(sqlCaptor.getValue().contains("CAST(:priority AS varchar)"));
        assertTrue(sqlCaptor.getValue().contains("CAST(:eventType AS varchar)"));
    }

    @Test
    void insertDeletesOrphanNotificationRowWhenAllRecipientsDeduped() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        UUID notifId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(jdbc.update(contains("INSERT INTO notifications"), any(MapSqlParameterSource.class))).thenReturn(1);
        when(jdbc.queryForList(contains("RETURNING user_id"), any(MapSqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of());

        JdbcNotificationRepository repo = new JdbcNotificationRepository(jdbc);
        NotificationRepositoryPort.NotificationRecord record = new NotificationRepositoryPort.NotificationRecord(
                notifId, NotificationEventType.SC_DELIVERED, NotificationPriority.NORMAL,
                "Title", "Body", "SIZE_CARD", UUID.randomUUID(), "SC_DELIVERED:1",
                null, Instant.now(), Instant.now().plusSeconds(3600));

        assertNull(repo.insertNotification(record, List.of(userId)));
        verify(jdbc).update(contains("DELETE FROM notifications"), any(MapSqlParameterSource.class));
    }

    @Test
    void insertReturnsInsertedRecipientIdsWithoutDeletingNotification() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        UUID notifId = UUID.randomUUID();
        UUID insertedUser = UUID.randomUUID();
        UUID duplicateUser = UUID.randomUUID();
        when(jdbc.update(contains("INSERT INTO notifications"), any(MapSqlParameterSource.class))).thenReturn(1);
        when(jdbc.queryForList(contains("RETURNING user_id"), any(MapSqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of(insertedUser));

        JdbcNotificationRepository repo = new JdbcNotificationRepository(jdbc);
        NotificationRepositoryPort.NotificationRecord record = new NotificationRepositoryPort.NotificationRecord(
                notifId, NotificationEventType.SC_DELIVERED, NotificationPriority.NORMAL,
                "Title", "Body", "SIZE_CARD", UUID.randomUUID(), "SC_DELIVERED:1",
                null, Instant.now(), Instant.now().plusSeconds(3600));

        List<UUID> inserted = repo.insertNotificationReturningInsertedRecipients(record, List.of(insertedUser, duplicateUser));
        assertEquals(List.of(insertedUser), inserted);
        verify(jdbc, never()).update(contains("DELETE FROM notifications"), any(MapSqlParameterSource.class));
    }
}
