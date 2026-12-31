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
        String normalizedRole = roleCode.trim().toUpperCase();
        Long roleExists = jdbc.queryForObject(
                "SELECT COUNT(*) FROM roles WHERE name = :roleCode",
                new MapSqlParameterSource("roleCode", normalizedRole),
                Long.class);
        if (roleExists == null || roleExists == 0L) {
            throw new ValidationException("Unknown role code: " + normalizedRole);
        }
        if (eventType == NotificationEventType.DAILY_REPORT_READY
                && !"ADMIN".equals(normalizedRole)
                && !"MANAGEMENT".equals(normalizedRole)) {
            throw new ValidationException("DAILY_REPORT_READY policy may include only ADMIN and MANAGEMENT roles");
        }
        if (!enabled) {
            Long otherEnabled = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM notification_policy_rules
                    WHERE event_type = :eventType AND enabled = TRUE AND role_code <> :roleCode
                    """, new MapSqlParameterSource()
                    .addValue("eventType", eventType.name())
                    .addValue("roleCode", normalizedRole), Long.class);
            if (otherEnabled == null || otherEnabled == 0L) {
                throw new BusinessRuleException(
                        "At least one enabled role is required for " + eventType);
            }
        }
        jdbc.update("""
                INSERT INTO notification_policy_rules (
                    id, event_type, role_code, enabled, default_priority, updated_by, updated_at
                ) VALUES (
                    :id, :eventType, :roleCode, :enabled, :priority, :actorId, :now
                )
                ON CONFLICT (event_type, role_code) DO UPDATE
                SET enabled = EXCLUDED.enabled,
                    default_priority = EXCLUDED.default_priority,
                    updated_by = EXCLUDED.updated_by,
                    updated_at = EXCLUDED.updated_at
                """, new MapSqlParameterSource()
                .addValue("id", UUID.randomUUID())
                .addValue("eventType", eventType.name())
                .addValue("roleCode", normalizedRole)
                .addValue("enabled", enabled)
                .addValue("priority", priority.name())
                .addValue("actorId", actorId)
                .addValue("now", Timestamp.from(Instant.now())));
        auditService.record(AuditEvent.of(
                AuditAction.UPDATE,
                "notification_policy_rules",
                eventType.name() + ":" + normalizedRole,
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

    @Transactional(readOnly = true)
    public List<UserOverrideView> listUserOverrides(UUID userId) {
        if (userId == null) {
            throw new ValidationException("userId is required");
        }
        return jdbc.query("""
                SELECT event_type, enabled, updated_at
                FROM user_notification_overrides
                WHERE user_id = :userId
                ORDER BY event_type
                """, new MapSqlParameterSource("userId", userId),
                (rs, i) -> new UserOverrideView(
                        NotificationEventType.valueOf(rs.getString("event_type")),
                        rs.getBoolean("enabled"),
                        rs.getTimestamp("updated_at").toInstant()));
    }

    @Transactional(readOnly = true)
    public List<MyAlertSettingView> listEffectiveSettingsForUser(UUID userId) {
        if (userId == null) {
            throw new ValidationException("userId is required");
        }
        List<PolicyRuleView> rules = jdbc.query("""
                SELECT p.id, p.event_type, p.role_code, p.enabled, p.default_priority, p.updated_at
                FROM notification_policy_rules p
                JOIN roles r ON r.name = p.role_code
                JOIN user_roles ur ON ur.role_id = r.id
                WHERE ur.user_id = :userId
                """, new MapSqlParameterSource("userId", userId),
                (rs, i) -> new PolicyRuleView(
                        rs.getObject("id", UUID.class),
                        NotificationEventType.valueOf(rs.getString("event_type")),
                        rs.getString("role_code"),
                        rs.getBoolean("enabled"),
                        NotificationPriority.valueOf(rs.getString("default_priority")),
                        rs.getTimestamp("updated_at").toInstant()));

        Map<NotificationEventType, Boolean> overrides = new java.util.EnumMap<>(NotificationEventType.class);
        jdbc.query("""
                SELECT event_type, enabled FROM user_notification_overrides WHERE user_id = :userId
                """, new MapSqlParameterSource("userId", userId),
                rs -> {
                    overrides.put(NotificationEventType.valueOf(rs.getString("event_type")), rs.getBoolean("enabled"));
                });

        Map<NotificationEventType, Boolean> emailSettings = new java.util.EnumMap<>(NotificationEventType.class);
        jdbc.query("""
                SELECT event_type, enabled FROM email_event_settings
                """, rs -> {
                    emailSettings.put(NotificationEventType.valueOf(rs.getString("event_type")), rs.getBoolean("enabled"));
                });

        java.util.List<MyAlertSettingView> result = new java.util.ArrayList<>();
        for (NotificationEventType eventType : NotificationEventType.values()) {
            List<NotificationPriority> enabledPriorities = new java.util.ArrayList<>();
            boolean roleEnabled = false;
            for (PolicyRuleView r : rules) {
                if (r.eventType() == eventType && r.enabled()) {
                    roleEnabled = true;
                    enabledPriorities.add(r.defaultPriority());
                }
            }
            Boolean override = overrides.get(eventType);
            boolean overridden = override != null;
            boolean effectiveEnabled = override != null ? Boolean.TRUE.equals(override) : roleEnabled;
            NotificationPriority priority = NotificationPriorityResolver.resolveHighest(
                    enabledPriorities, NotificationPriority.NORMAL);
            boolean emailEnabled = Boolean.TRUE.equals(emailSettings.get(eventType));
            result.add(new MyAlertSettingView(
                    eventType, roleEnabled, overridden, effectiveEnabled, priority, emailEnabled));
        }
        return result;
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

    public record UserOverrideView(
            NotificationEventType eventType,
            boolean enabled,
            Instant updatedAt
    ) {
    }

    public record MyAlertSettingView(
            NotificationEventType eventType,
            boolean roleEnabled,
            boolean overridden,
            boolean effectiveEnabled,
            NotificationPriority priority,
            boolean emailEnabled
    ) {
    }
}
