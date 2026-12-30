package com.velan.production.notification;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.api.NotificationProperties;
import com.velan.production.notification.api.NotificationRepositoryPort;
import com.velan.production.notification.internal.application.NotificationInboxService;
import com.velan.production.notification.internal.application.NotificationModuleMap;
import com.velan.production.notification.internal.application.NotificationPolicyService;
import com.velan.production.notification.internal.application.NotificationPriorityResolver;
import com.velan.production.notification.internal.application.NotificationRetentionJob;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.domain.AppModule;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationEngineMatrix376bTests {

    private static final Instant NOW = Instant.parse("2026-12-12T11:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test void moduleMapCoversAllEventTypes() {
        for (NotificationEventType t : NotificationEventType.values()) {
            assertNotNull(NotificationModuleMap.moduleFor(t));
        }
    }

    @Test void moduleMapMatchesDecisions() {
        assertEquals(AppModule.SIZE_CARDS, NotificationModuleMap.moduleFor(NotificationEventType.SC_DELIVERED));
        assertEquals(AppModule.QUALITY, NotificationModuleMap.moduleFor(NotificationEventType.QC_PENDING_DISPOSITION));
        assertEquals(AppModule.MATERIAL, NotificationModuleMap.moduleFor(NotificationEventType.MATERIAL_READY));
        assertEquals(AppModule.MATERIAL, NotificationModuleMap.moduleFor(NotificationEventType.MATERIAL_REDUCED));
        assertEquals(AppModule.VENDOR, NotificationModuleMap.moduleFor(NotificationEventType.VENDOR_DC_ATTENTION));
        assertEquals(AppModule.INTEGRATION, NotificationModuleMap.moduleFor(NotificationEventType.ECR_DELIVERY_FAILED));
        assertEquals(AppModule.QUALITY, NotificationModuleMap.moduleFor(NotificationEventType.REPLACEMENT_AWAITING_RELEASE));
        assertEquals(AppModule.EXECUTION, NotificationModuleMap.moduleFor(NotificationEventType.DAILY_PRIORITY_ASSIGNED));
    }

    @Test void policyUpdateRuleSucceeds() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        AuditService audit = mock(AuditService.class);
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), org.mockito.ArgumentMatchers.eq(Long.class)))
                .thenReturn(1L);
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(1);
        new NotificationPolicyService(jdbc, audit)
                .updateRule(NotificationEventType.SC_DELIVERED, "PM", true, NotificationPriority.HIGH, UUID.randomUUID());
        verify(audit).record(any());
    }

    @Test void policySetOverrideSucceeds() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        AuditService audit = mock(AuditService.class);
        new NotificationPolicyService(jdbc, audit)
                .setUserOverride(UUID.randomUUID(), NotificationEventType.SC_DELIVERED, false, UUID.randomUUID());
        verify(audit).record(any());
    }

    @Test void policyClearOverrideSucceeds() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        AuditService audit = mock(AuditService.class);
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(1);
        assertEquals(1, new NotificationPolicyService(jdbc, audit)
                .clearUserOverride(UUID.randomUUID(), NotificationEventType.SC_DELIVERED, UUID.randomUUID()));
    }

    @Test void policyRejectsNullEventType() {
        NotificationPolicyService svc = new NotificationPolicyService(mock(NamedParameterJdbcTemplate.class), mock(AuditService.class));
        assertThrows(ValidationException.class, () -> svc.updateRule(null, "PM", true, NotificationPriority.NORMAL, UUID.randomUUID()));
    }

    @Test void policyRejectsBlankRole() {
        NotificationPolicyService svc = new NotificationPolicyService(mock(NamedParameterJdbcTemplate.class), mock(AuditService.class));
        assertThrows(ValidationException.class, () -> svc.updateRule(NotificationEventType.SC_DELIVERED, " ", true, NotificationPriority.NORMAL, UUID.randomUUID()));
    }

    @Test void policyRejectsNullPriority() {
        NotificationPolicyService svc = new NotificationPolicyService(mock(NamedParameterJdbcTemplate.class), mock(AuditService.class));
        assertThrows(ValidationException.class, () -> svc.updateRule(NotificationEventType.SC_DELIVERED, "PM", true, null, UUID.randomUUID()));
    }

    @Test void inboxListUsesCallerIdOnly() {
        NotificationRepositoryPort repo = mock(NotificationRepositoryPort.class);
        UUID caller = UUID.randomUUID();
        new NotificationInboxService(repo, FIXED_CLOCK).list(caller, 0, 20, null, null, null);
        verify(repo).listInbox(caller, 0, 20, null, null, null);
    }

    @Test void inboxMarkReadUsesCallerIdOnly() {
        NotificationRepositoryPort repo = mock(NotificationRepositoryPort.class);
        UUID caller = UUID.randomUUID();
        UUID notifId = UUID.randomUUID();
        new NotificationInboxService(repo, FIXED_CLOCK).markRead(caller, notifId);
        verify(repo).markRead(caller, notifId, NOW);
    }

    @Test void inboxDismissUsesCallerIdOnly() {
        NotificationRepositoryPort repo = mock(NotificationRepositoryPort.class);
        UUID caller = UUID.randomUUID();
        UUID notifId = UUID.randomUUID();
        new NotificationInboxService(repo, FIXED_CLOCK).dismiss(caller, notifId);
        verify(repo).dismiss(caller, notifId, NOW);
    }

    @Test void inboxUnreadCountUsesCallerIdOnly() {
        NotificationRepositoryPort repo = mock(NotificationRepositoryPort.class);
        UUID caller = UUID.randomUUID();
        new NotificationInboxService(repo, FIXED_CLOCK).unreadCount(caller);
        verify(repo).countUnread(caller);
    }

    @Test void retentionSecondRunDeletesNothing() {
        NotificationRepositoryPort repo = mock(NotificationRepositoryPort.class);
        when(repo.deleteExpired(NOW)).thenReturn(0);
        new NotificationRetentionJob(repo, NotificationProperties.defaults(), FIXED_CLOCK).cleanupExpired();
        verify(repo).deleteExpired(NOW);
    }

    @Test void priorityMixedResolvesHighest() {
        assertEquals(NotificationPriority.CRITICAL, NotificationPriorityResolver.resolveHighest(
                List.of(NotificationPriority.NORMAL, NotificationPriority.CRITICAL, NotificationPriority.HIGH),
                NotificationPriority.NORMAL));
        assertEquals(NotificationPriority.HIGH, NotificationPriorityResolver.resolveHighest(
                List.of(NotificationPriority.NORMAL, NotificationPriority.HIGH),
                NotificationPriority.NORMAL));
    }
}
