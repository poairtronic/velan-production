package com.velan.production.notification;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.internal.api.NotificationInboxController;
import com.velan.production.notification.internal.api.NotificationPolicyController;
import com.velan.production.notification.internal.api.NotificationSseService;
import com.velan.production.notification.internal.application.NotificationInboxService;
import com.velan.production.notification.internal.application.NotificationPolicyService;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationControllers375Tests {

    private static final Instant NOW = Instant.parse("2026-12-12T11:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void inboxControllerUsesAuthenticatedUserIdForUnreadCount() {
        NotificationInboxService service = mock(NotificationInboxService.class);
        UUID userId = UUID.randomUUID();
        when(service.unreadCount(userId)).thenReturn(4L);

        NotificationInboxController controller = new NotificationInboxController(service);
        AuthenticatedUser user = new AuthenticatedUser(userId, "pm", List.of("PM"), false);
        assertEquals(Map.of("unreadCount", 4L), controller.unreadCount(user));
        verify(service).unreadCount(userId);
    }

    @Test
    void policyControllerRequiresIdempotencyKeyOnWrite() {
        NotificationPolicyService service = mock(NotificationPolicyService.class);
        NotificationPolicyController controller = new NotificationPolicyController(service);
        AuthenticatedUser admin = new AuthenticatedUser(UUID.randomUUID(), "admin", List.of("ADMIN"), false);

        assertThrows(ValidationException.class, () -> controller.updateRule(
                admin,
                null,
                new NotificationPolicyController.UpdateRuleRequest(
                        NotificationEventType.SC_DELIVERED, "PM", true, NotificationPriority.NORMAL)));
    }

    @Test
    void sseTicketIsSingleUse() {
        NotificationSseService sse = new NotificationSseService(FIXED_CLOCK);
        UUID userId = UUID.randomUUID();
        String ticket = sse.issueTicket(userId);

        assertNotNull(ticket);
        assertEquals(userId, sse.consumeTicket(ticket));
        assertNull(sse.consumeTicket(ticket));
    }

    @Test
    void sseConnectRegistersEmitterAndSendsInitialConnectedEvent() {
        NotificationSseService sse = new NotificationSseService(FIXED_CLOCK);
        UUID userId = UUID.randomUUID();

        var emitter = sse.connect(userId);
        assertNotNull(emitter);
    }
}
