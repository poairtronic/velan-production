package com.velan.production.notification;

import com.velan.production.notification.api.NotificationRecipientResolverPort;
import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.internal.application.RecipientResolver;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RecipientResolverTests {

    @Test
    void resolveDailyReportReadyQueriesUserPermissionOverridesNotNonexistentModuleTable() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        UUID expected = UUID.randomUUID();
        when(jdbc.queryForList(any(String.class), any(MapSqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of(expected));

        RecipientResolver resolver = new RecipientResolver(jdbc);
        Set<UUID> result = resolver.resolveRecipients(
                NotificationEventType.DAILY_REPORT_READY,
                NotificationRecipientResolverPort.RecipientScope.global());

        assertEquals(Set.of(expected), result);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> paramsCaptor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).queryForList(sqlCaptor.capture(), paramsCaptor.capture(), eq(UUID.class));

        String sql = sqlCaptor.getValue();
        assertTrue(sql.contains("user_permission_overrides"));
        assertFalse(sql.contains("user_module_overrides"));
        assertTrue(sql.contains("CAST(:sectionId AS uuid)"));
        assertEquals(java.sql.Types.OTHER, paramsCaptor.getValue().getSqlType("sectionId"));
        @SuppressWarnings("unchecked")
        List<String> perms = (List<String>) paramsCaptor.getValue().getValue("modulePermissions");
        assertTrue(perms.contains("REPORTS_VIEW"));
    }

    @Test
    void resolveDailyPriorityAssignedQueriesUserPermissionOverrides() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        UUID opId = UUID.randomUUID();
        when(jdbc.queryForList(any(String.class), any(MapSqlParameterSource.class), eq(UUID.class)))
                .thenReturn(List.of(opId));

        RecipientResolver resolver = new RecipientResolver(jdbc);
        Set<UUID> result = resolver.resolveRecipients(
                NotificationEventType.DAILY_PRIORITY_ASSIGNED,
                new NotificationRecipientResolverPort.RecipientScope(null, opId, null));

        assertEquals(Set.of(opId), result);
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForList(sqlCaptor.capture(), any(MapSqlParameterSource.class), eq(UUID.class));
        assertTrue(sqlCaptor.getValue().contains("user_permission_overrides"));
        assertFalse(sqlCaptor.getValue().contains("user_module_overrides"));
    }
}
