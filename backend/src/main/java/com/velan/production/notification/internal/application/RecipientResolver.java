package com.velan.production.notification.internal.application;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.NotificationRecipientResolverPort;
import com.velan.production.shared.security.PermissionCatalog;
import com.velan.production.shared.security.domain.AppModule;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Types;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class RecipientResolver implements NotificationRecipientResolverPort {

    private static final UUID SYSTEM_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000000");

    private final NamedParameterJdbcTemplate jdbc;

    public RecipientResolver(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Autowired
    public RecipientResolver(ObjectProvider<NamedParameterJdbcTemplate> jdbcProvider) {
        this(jdbcProvider != null ? jdbcProvider.getIfAvailable() : null);
    }

    @Override
    public Set<UUID> resolveRecipients(NotificationEventType eventType, RecipientScope scope) {
        AppModule module = NotificationModuleMap.moduleFor(eventType);
        List<String> modulePermissions = PermissionCatalog.permissionsForModule(module).stream()
                .map(p -> p.code())
                .toList();
        if (eventType == NotificationEventType.DAILY_PRIORITY_ASSIGNED) {
            if (scope == null || scope.assignedOperatorId() == null) {
                return Set.of();
            }
            List<UUID> ids = jdbc.queryForList("""
                    SELECT u.id
                    FROM users u
                    WHERE u.id = :userId
                      AND u.active = TRUE
                      AND u.id <> :systemId
                      AND NOT EXISTS (
                          SELECT 1 FROM user_notification_overrides o
                          WHERE o.user_id = u.id AND o.event_type = :eventType AND o.enabled = FALSE
                      )
                      AND NOT EXISTS (
                          SELECT 1 FROM user_permission_overrides upo
                          WHERE upo.user_id = u.id AND upo.permission IN (:modulePermissions) AND upo.effect = 'DENY'
                      )
                    """, new MapSqlParameterSource()
                    .addValue("userId", scope.assignedOperatorId())
                    .addValue("systemId", SYSTEM_USER_ID)
                    .addValue("eventType", eventType.name())
                    .addValue("modulePermissions", modulePermissions), UUID.class);
            return new LinkedHashSet<>(ids);
        }

        UUID sectionId = scope != null ? scope.sectionId() : null;
        List<UUID> ids = jdbc.queryForList("""
                SELECT DISTINCT u.id
                FROM users u
                WHERE u.active = TRUE
                  AND u.id <> :systemId
                  AND (
                      EXISTS (
                          SELECT 1 FROM user_notification_overrides o
                          WHERE o.user_id = u.id AND o.event_type = :eventType AND o.enabled = TRUE
                      )
                      OR (
                          EXISTS (
                              SELECT 1
                              FROM user_roles ur
                              JOIN roles r ON r.id = ur.role_id
                              JOIN notification_policy_rules p
                                ON p.role_code = r.name AND p.event_type = :eventType AND p.enabled = TRUE
                              WHERE ur.user_id = u.id
                                AND (
                                    CAST(:sectionId AS uuid) IS NULL
                                    OR r.name <> 'QC'
                                    OR EXISTS (
                                        SELECT 1 FROM user_sections us
                                        WHERE us.user_id = u.id AND us.section_id = CAST(:sectionId AS uuid)
                                    )
                                )
                          )
                          AND NOT EXISTS (
                              SELECT 1 FROM user_notification_overrides o
                              WHERE o.user_id = u.id AND o.event_type = :eventType AND o.enabled = FALSE
                          )
                      )
                  )
                  AND NOT EXISTS (
                      SELECT 1 FROM user_permission_overrides upo
                      WHERE upo.user_id = u.id AND upo.permission IN (:modulePermissions) AND upo.effect = 'DENY'
                  )
                """, new MapSqlParameterSource()
                .addValue("eventType", eventType.name())
                .addValue("systemId", SYSTEM_USER_ID)
                .addValue("sectionId", sectionId, Types.OTHER)
                .addValue("modulePermissions", modulePermissions), UUID.class);
        return new LinkedHashSet<>(ids);
    }
}
