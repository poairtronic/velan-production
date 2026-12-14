package com.velan.production.notification.internal.application;

import com.velan.production.notification.api.EmailOutboxStorePort;
import com.velan.production.notification.api.MailGatewayPort;
import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.PageQuery;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class EmailNotificationAdminService {

    private final NamedParameterJdbcTemplate jdbc;
    private final MailGatewayPort mailGateway;
    private final AuditService auditService;

    public EmailNotificationAdminService(
            NamedParameterJdbcTemplate jdbc,
            MailGatewayPort mailGateway,
            AuditService auditService) {
        this.jdbc = jdbc;
        this.mailGateway = mailGateway;
        this.auditService = auditService;
    }

    @Autowired
    public EmailNotificationAdminService(
            ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider,
            MailGatewayPort mailGateway,
            AuditService auditService) {
        this(jdbcProvider != null ? jdbcProvider.getIfAvailable() : null, mailGateway, auditService);
    }

    @Transactional(readOnly = true)
    public List<EmailEventSettingView> listSettings() {
        return jdbc.query("""
                SELECT event_type, enabled, updated_at
                FROM email_event_settings
                ORDER BY event_type
                """, (rs, i) -> new EmailEventSettingView(
                NotificationEventType.valueOf(rs.getString("event_type")),
                rs.getBoolean("enabled"),
                rs.getTimestamp("updated_at").toInstant()
        ));
    }

    @Transactional
    public void updateSetting(NotificationEventType eventType, boolean enabled, UUID actorId) {
        if (eventType == null || actorId == null) {
            throw new ValidationException("eventType and actorId are required");
        }
        int updated = jdbc.update("""
                UPDATE email_event_settings
                SET enabled = :enabled, updated_by = :actorId, updated_at = :now
                WHERE event_type = :eventType
                """, new MapSqlParameterSource()
                .addValue("enabled", enabled)
                .addValue("actorId", actorId)
                .addValue("now", Timestamp.from(Instant.now()))
                .addValue("eventType", eventType.name()));
        if (updated == 0) {
            throw new NotFoundException("Email event setting not found: " + eventType);
        }
        auditService.record(AuditEvent.of(
                AuditAction.UPDATE,
                "email_event_settings",
                eventType.name(),
                null,
                null,
                Map.of("enabled", enabled),
                "Updated email event setting"));
    }

    @Transactional(readOnly = true)
    public PageQuery.PageResult<EmailOutboxSummaryView> listOutbox(Integer page, Integer size, String status) {
        int safePage = page == null || page < 0 ? 0 : page;
        int safeSize = size == null || size <= 0 ? 20 : Math.min(size, 100);
        String normalizedStatus = null;
        if (status != null && !status.isBlank()) {
            normalizedStatus = status.trim().toUpperCase();
            try {
                com.velan.production.notification.api.domain.EmailOutboxStatus.valueOf(normalizedStatus);
            } catch (IllegalArgumentException ex) {
                throw new ValidationException("Unknown email outbox status: " + status);
            }
        }

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("status", normalizedStatus)
                .addValue("limit", safeSize)
                .addValue("offset", (long) safePage * safeSize);

        Long total = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM email_outbox
                WHERE (CAST(:status AS VARCHAR) IS NULL OR status = CAST(:status AS VARCHAR))
                """, params, Long.class);
        long totalElements = total != null ? total : 0L;

        List<EmailOutboxSummaryView> items = jdbc.query("""
                SELECT id, notification_id, recipient_user_id, to_email, subject,
                       status, attempts, next_attempt_at, last_error, sent_at, created_at, updated_at
                FROM email_outbox
                WHERE (CAST(:status AS VARCHAR) IS NULL OR status = CAST(:status AS VARCHAR))
                ORDER BY created_at DESC
                LIMIT :limit OFFSET :offset
                """, params, (rs, i) -> new EmailOutboxSummaryView(
                rs.getObject("id", UUID.class),
                rs.getObject("notification_id", UUID.class),
                rs.getObject("recipient_user_id", UUID.class),
                rs.getString("to_email"),
                rs.getString("subject"),
                com.velan.production.notification.api.domain.EmailOutboxStatus.valueOf(rs.getString("status")),
                rs.getInt("attempts"),
                rs.getTimestamp("next_attempt_at").toInstant(),
                rs.getString("last_error"),
                rs.getTimestamp("sent_at") != null ? rs.getTimestamp("sent_at").toInstant() : null,
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()
        ));

        int totalPages = safeSize > 0 ? (int) Math.ceil((double) totalElements / safeSize) : 0;
        return new PageQuery.PageResult<>(items, safePage, safeSize, totalElements, totalPages);
    }

    @Transactional
    public void retryOutbox(UUID id, String reason, Boolean confirmAmbiguous, UUID actorId) {
        if (reason == null || reason.isBlank()) {
            throw new ValidationException("reason is required");
        }
        String currentStatus = jdbc.query("""
                SELECT status FROM email_outbox WHERE id = :id
                """, new MapSqlParameterSource("id", id),
                rs -> rs.next() ? rs.getString("status") : null);
        if (currentStatus == null) {
            throw new NotFoundException("Email outbox row not found: " + id);
        }
        if ("AMBIGUOUS".equals(currentStatus) && !Boolean.TRUE.equals(confirmAmbiguous)) {
            throw new BusinessRuleException("confirmAmbiguous=true is required to retry an AMBIGUOUS email outbox row");
        }
        if (!"DEAD_LETTER".equals(currentStatus) && !"AMBIGUOUS".equals(currentStatus)) {
            throw new BusinessRuleException("Only DEAD_LETTER or AMBIGUOUS rows can be retried; current=" + currentStatus);
        }
        Instant now = Instant.now();
        int updated = jdbc.update("""
                UPDATE email_outbox
                SET status = 'PENDING',
                    attempts = 0,
                    next_attempt_at = :now,
                    last_error = NULL,
                    updated_at = :now
                WHERE id = :id AND status = :expectedStatus
                """, new MapSqlParameterSource()
                .addValue("id", id)
                .addValue("expectedStatus", currentStatus)
                .addValue("now", Timestamp.from(now)));
        if (updated == 0) {
            throw new com.velan.production.shared.error.ConflictException("Email outbox row status changed concurrently: " + id);
        }

        auditService.record(AuditEvent.of(
                AuditAction.UPDATE,
                "email_outbox",
                id.toString(),
                null,
                null,
                Map.of("previousStatus", currentStatus, "reason", reason.trim()),
                "Manual retry of email outbox row"));
    }

    public MailGatewayPort.MailSendResult sendTestEmail(UUID actorId) {
        if (actorId == null) {
            throw new ValidationException("actorId is required");
        }
        String email = jdbc.query("""
                SELECT email FROM users WHERE id = :id
                """, new MapSqlParameterSource("id", actorId),
                rs -> rs.next() ? rs.getString("email") : null);
        if (email == null || email.isBlank()) {
            throw new ValidationException("Current admin user does not have an email address configured");
        }
        return mailGateway.send(
                email.trim(),
                "Velan Production — Test Email",
                "This is a test email triggered by Admin user " + actorId + "."
        );
    }

    public record EmailEventSettingView(
            NotificationEventType eventType,
            boolean enabled,
            Instant updatedAt
    ) {
    }

    public record EmailOutboxSummaryView(
            UUID id,
            UUID notificationId,
            UUID recipientUserId,
            String toEmail,
            String subject,
            com.velan.production.notification.api.domain.EmailOutboxStatus status,
            int attempts,
            Instant nextAttemptAt,
            String lastError,
            Instant sentAt,
            Instant createdAt,
            Instant updatedAt
    ) {
    }
}
