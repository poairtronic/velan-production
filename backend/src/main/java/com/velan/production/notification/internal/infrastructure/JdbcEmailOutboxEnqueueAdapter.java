package com.velan.production.notification.internal.infrastructure;

import com.velan.production.notification.api.domain.EmailMode;
import com.velan.production.notification.api.EmailOutboxEnqueuePort;
import com.velan.production.notification.api.EmailProperties;
import com.velan.production.notification.api.NotificationRepositoryPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

@Component
public class JdbcEmailOutboxEnqueueAdapter implements EmailOutboxEnqueuePort {

    private static final Logger log = LoggerFactory.getLogger(JdbcEmailOutboxEnqueueAdapter.class);
    private static final Pattern SIMPLE_EMAIL_PATTERN = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final NamedParameterJdbcTemplate jdbc;
    private final EmailProperties emailProperties;

    public JdbcEmailOutboxEnqueueAdapter(NamedParameterJdbcTemplate jdbc, EmailProperties emailProperties) {
        this.jdbc = jdbc;
        this.emailProperties = emailProperties != null ? emailProperties : EmailProperties.defaults();
    }

    @Autowired
    public JdbcEmailOutboxEnqueueAdapter(
            ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider,
            EmailProperties emailProperties) {
        this(jdbcProvider != null ? jdbcProvider.getIfAvailable() : null, emailProperties);
    }

    @Override
    public void enqueueForNotification(
            NotificationRepositoryPort.NotificationRecord notification,
            List<UUID> recipientUserIds) {
        if (emailProperties.mode() == EmailMode.DISABLED) {
            return;
        }
        if (notification == null || recipientUserIds == null || recipientUserIds.isEmpty()) {
            return;
        }

        Boolean eventEnabled = jdbc.query("""
                SELECT enabled FROM email_event_settings WHERE event_type = :eventType
                """, new MapSqlParameterSource("eventType", notification.eventType().name()),
                rs -> rs.next() ? rs.getBoolean("enabled") : Boolean.FALSE);
        if (!Boolean.TRUE.equals(eventEnabled)) {
            return;
        }

        List<RecipientEmail> recipients = jdbc.query("""
                SELECT nr.user_id, u.email
                FROM notification_recipients nr
                JOIN users u ON u.id = nr.user_id
                WHERE nr.notification_id = :notificationId
                """, new MapSqlParameterSource()
                .addValue("notificationId", notification.id()),
                (rs, i) -> new RecipientEmail(rs.getObject("user_id", UUID.class), rs.getString("email")));

        for (RecipientEmail recipient : recipients) {
            String email = recipient.email() != null ? recipient.email().trim() : null;
            if (email == null || email.isEmpty() || !SIMPLE_EMAIL_PATTERN.matcher(email).matches()) {
                log.warn("Skipping email notification for userId={} due to missing or invalid email", recipient.userId());
                continue;
            }
            jdbc.update("""
                    INSERT INTO email_outbox (
                        id, notification_id, recipient_user_id, to_email, subject, body,
                        status, attempts, next_attempt_at, created_at, updated_at
                    ) VALUES (
                        :id, :notificationId, :recipientUserId, :toEmail, :subject, :body,
                        'PENDING', 0, :now, :now, :now
                    )
                    ON CONFLICT (notification_id, recipient_user_id) DO NOTHING
                    """, new MapSqlParameterSource()
                    .addValue("id", UUID.randomUUID())
                    .addValue("notificationId", notification.id())
                    .addValue("recipientUserId", recipient.userId())
                    .addValue("toEmail", email)
                    .addValue("subject", notification.title())
                    .addValue("body", notification.body())
                    .addValue("now", Timestamp.from(notification.createdAt())));
        }
    }

    private record RecipientEmail(UUID userId, String email) {
    }
}
