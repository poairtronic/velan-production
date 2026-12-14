package com.velan.production.notification;

import com.velan.production.notification.api.domain.EmailMode;
import com.velan.production.notification.api.EmailProperties;
import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.api.NotificationRepositoryPort;
import com.velan.production.notification.internal.infrastructure.JdbcEmailOutboxEnqueueAdapter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JdbcEmailOutboxEnqueueAdapterTest {

    private NamedParameterJdbcTemplate jdbc;
    private NotificationRepositoryPort.NotificationRecord record;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        record = new NotificationRepositoryPort.NotificationRecord(
                UUID.randomUUID(),
                NotificationEventType.QC_PENDING_DISPOSITION,
                NotificationPriority.HIGH,
                "Title",
                "Body",
                null,
                null,
                null,
                null,
                Instant.now(),
                Instant.now().plus(Duration.ofDays(30))
        );
    }

    private JdbcEmailOutboxEnqueueAdapter adapter(EmailMode mode) {
        return new JdbcEmailOutboxEnqueueAdapter(
                jdbc,
                new EmailProperties(mode, "noreply@velan.test", 10, Duration.ofSeconds(10), Duration.ofMinutes(5), 30));
    }

    @Test
    @SuppressWarnings("unchecked")
    void disabledModeDoesNotQueryOrInsert() {
        adapter(EmailMode.DISABLED).enqueueForNotification(record, List.of(UUID.randomUUID()));
        verify(jdbc, never()).query(anyString(), any(SqlParameterSource.class), any(ResultSetExtractor.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void toggleOffDoesNotInsert() {
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(ResultSetExtractor.class))).thenReturn(Boolean.FALSE);
        adapter(EmailMode.LIVE).enqueueForNotification(record, List.of(UUID.randomUUID()));
        verify(jdbc, never()).update(anyString(), any(SqlParameterSource.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void invalidEmailIsSkipped() throws Exception {
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(ResultSetExtractor.class))).thenReturn(Boolean.TRUE);
        Class<?> recipientClass = Class.forName("com.velan.production.notification.internal.infrastructure.JdbcEmailOutboxEnqueueAdapter$RecipientEmail");
        var ctor = recipientClass.getDeclaredConstructor(UUID.class, String.class);
        ctor.setAccessible(true);
        Object invalid = ctor.newInstance(UUID.randomUUID(), "not-an-email");
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(List.of(invalid));

        adapter(EmailMode.LIVE).enqueueForNotification(record, List.of(UUID.randomUUID()));
        verify(jdbc, never()).update(anyString(), any(SqlParameterSource.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void validEmailInsertsOutboxRow() throws Exception {
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(ResultSetExtractor.class))).thenReturn(Boolean.TRUE);
        Class<?> recipientClass = Class.forName("com.velan.production.notification.internal.infrastructure.JdbcEmailOutboxEnqueueAdapter$RecipientEmail");
        var ctor = recipientClass.getDeclaredConstructor(UUID.class, String.class);
        ctor.setAccessible(true);
        Object valid = ctor.newInstance(UUID.randomUUID(), "pm@velan.test");
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(List.of(valid));

        adapter(EmailMode.LIVE).enqueueForNotification(record, List.of(UUID.randomUUID()));
        verify(jdbc).update(anyString(), any(SqlParameterSource.class));
    }
}
