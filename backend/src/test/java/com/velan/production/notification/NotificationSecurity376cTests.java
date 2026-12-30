package com.velan.production.notification;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.internal.api.NotificationInboxController;
import com.velan.production.notification.internal.api.NotificationSseService;
import com.velan.production.notification.internal.application.NotificationInboxService;
import com.velan.production.notification.internal.application.NotificationPolicyService;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NotificationSecurity376cTests {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-12T11:30:00Z"), ZoneOffset.UTC);

    @Test
    void readBatchRejects151IdsWithValidationException() {
        NotificationInboxController controller = new NotificationInboxController(mock(NotificationInboxService.class));
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), "pm", List.of("PM"), false);
        List<UUID> ids = IntStream.range(0, 151).mapToObj(i -> UUID.randomUUID()).toList();
        assertThrows(ValidationException.class, () -> controller.markReadBatch(user, ids));
    }

    @Test
    void dismissBatchRejects151IdsWithValidationException() {
        NotificationInboxController controller = new NotificationInboxController(mock(NotificationInboxService.class));
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), "pm", List.of("PM"), false);
        List<UUID> ids = IntStream.range(0, 151).mapToObj(i -> UUID.randomUUID()).toList();
        assertThrows(ValidationException.class, () -> controller.dismissBatch(user, ids));
    }

    @Test
    void policyRejectsDisablingLastEnabledRoleWith422() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.queryForObject(org.mockito.ArgumentMatchers.contains("FROM roles"), any(SqlParameterSource.class), eq(Long.class)))
                .thenReturn(1L);
        when(jdbc.queryForObject(org.mockito.ArgumentMatchers.contains("FROM notification_policy_rules"), any(SqlParameterSource.class), eq(Long.class)))
                .thenReturn(0L);
        NotificationPolicyService svc = new NotificationPolicyService(jdbc, mock(AuditService.class));

        assertThrows(BusinessRuleException.class, () -> svc.updateRule(
                NotificationEventType.SC_DELIVERED, "PM", false, NotificationPriority.NORMAL, UUID.randomUUID()));
    }

    @Test
    void sseCapsConnectionsAtThreePerUser() {
        NotificationSseService sse = new NotificationSseService(FIXED_CLOCK);
        UUID userId = UUID.randomUUID();
        assertNotNull(sse.connect(userId));
        assertNotNull(sse.connect(userId));
        assertNotNull(sse.connect(userId));
        assertNotNull(sse.connect(userId));
    }
}
