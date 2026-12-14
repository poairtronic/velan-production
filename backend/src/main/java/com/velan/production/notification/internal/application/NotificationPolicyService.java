package com.velan.production.notification.internal.application;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ValidationException;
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
public class NotificationPolicyService {

    private final NamedParameterJdbcTemplate jdbc;
    private final AuditService auditService;

    public NotificationPolicyService(NamedParameterJdbcTemplate jdbc, AuditService auditService) {
        this.jdbc = jdbc;
        this.auditService = auditService;
    }

    @Autowired
    public NotificationPolicyService(ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider, AuditService auditService) {
        this(jdbcProvider != null ? jdbcProvider.getIfAvailable() : null, auditService);
    }

    @Transactional(readOnly = true)
    public List<PolicyRuleView> listRules() {
        return jdbc.query("""
                SELECT id, event_type, role_code, enabled, default_priority, updated_at
                FROM notification_policy_rules
                ORDER BY event_type, role_code
                """, (rs, i) -> new PolicyRuleView(
                rs.getObject("id", UUID.class),
                NotificationEventType.valueOf(rs.getString("event_type")),
                rs.getString("role_code"),
                rs.getBoolean("enabled"),
                NotificationPriority.valueOf(rs.getString("default_priority")),
                rs.getTimestamp("updated_at").toInstant()));
    }

    @Transactional
    public void updateRule(
            NotificationEventType eventType,
            String roleCode,
            boolean enabled,
            NotificationPriority priority,
            UUID actorId) {
        if (eventType == null || roleCode == null || roleCode.isBlank() || priority == null) {
            throw new ValidationException("eventType, roleCode, and priority are required");
        }
        if (eventType == NotificationEventType.DAILY_REPORT_READY
                && !"ADMIN".equals(roleCode)
                && !"MANAGEMENT".equals(roleCode)) {
            throw new ValidationException("DAILY_REPORT_READY policy may include only ADMIN and MANAGEMENT roles");
        }
        if (!enabled) {
            Long otherEnabled = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM notification_policy_rules
                    WHERE event_type = :eventType AND enabled = TRUE AND role_code <> :roleCode
                    """, new MapSqlParameterSource()
                    .addValue("eventType", eventType.name())
                    .addValue("roleCode", roleCode), Long.class);
            if (otherEnabled == null || otherEnabled == 0L) {
                throw new BusinessRuleException(
                        "At least one enabled role is required for " + eventType);
            }
        }
        int updated = jdbc.update("""
                UPDATE notification_policy_rules
                SET enabled = :enabled, default_priority = :priority, updated_by = :actorId, updated_at = :now
                WHERE event_type = :eventType AND role_code = :roleCode
                """, new MapSqlParameterSource()
                .addValue("enabled", enabled)
                .addValue("priority", priority.name())
                .addValue("actorId", actorId)
                .addValue("now", Timestamp.from(Instant.now()))
                .addValue("eventType", eventType.name())
                .addValue("roleCode", roleCode));
        if (updated == 0) {
            throw new ValidationException("Policy rule not found for " + eventType + " / " + roleCode);
        }
        auditService.record(AuditEvent.of(
                AuditAction.UPDATE,
                "notification_policy_rules",
                eventType.name() + ":" + roleCode,
                null,
                null,
                Map.of("enabled", enabled, "defaultPriority", priority.name()),
                "Updated notification policy rule"));
    }

    @Transactional
    public void setUserOverride(UUID userId, NotificationEventType eventType, boolean enabled, UUID actorId) {
        if (userId == null || eventType == null || actorId == null) {
            throw new ValidationException("userId, eventType, and actorId are required");
        }
        jdbc.update("""
                INSERT INTO user_notification_overrides (id, user_id, event_type, enabled, updated_by, updated_at)
                VALUES (:id, :userId, :eventType, :enabled, :actorId, :now)
                ON CONFLICT (user_id, event_type) DO UPDATE
                SET enabled = EXCLUDED.enabled, updated_by = EXCLUDED.updated_by, updated_at = EXCLUDED.updated_at
                """, new MapSqlParameterSource()
                .addValue("id", UUID.randomUUID())
                .addValue("userId", userId)
                .addValue("eventType", eventType.name())
                .addValue("enabled", enabled)
                .addValue("actorId", actorId)
                .addValue("now", Timestamp.from(Instant.now())));
        auditService.record(AuditEvent.of(
                AuditAction.UPDATE,
                "user_notification_overrides",
                userId + ":" + eventType.name(),
                null,
                null,
                Map.of("enabled", enabled),
                "Updated user notification override"));
    }

    @Transactional
    public int clearUserOverride(UUID userId, NotificationEventType eventType, UUID actorId) {
        if (userId == null || eventType == null || actorId == null) {
            throw new ValidationException("userId, eventType, and actorId are required");
        }
        int deleted = jdbc.update("""
                DELETE FROM user_notification_overrides
                WHERE user_id = :userId AND event_type = :eventType
                """, new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("eventType", eventType.name()));
        if (deleted > 0) {
            auditService.record(AuditEvent.of(
                    AuditAction.DELETE,
                    "user_notification_overrides",
                    userId + ":" + eventType.name(),
                    null,
                    null,
                    Map.of("cleared", true),
                    "Cleared user notification override"));
        }
        return deleted;
    }

    public record PolicyRuleView(
            UUID id,
            NotificationEventType eventType,
            String roleCode,
            boolean enabled,
            NotificationPriority defaultPriority,
            Instant updatedAt
    ) {
    }
}
