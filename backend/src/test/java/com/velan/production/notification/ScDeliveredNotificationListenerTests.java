package com.velan.production.notification;

import com.velan.production.execution.api.SizeCardDeliveredEvent;
import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.api.NotificationProducerPort;
import com.velan.production.notification.internal.application.ScDeliveredNotificationListener;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ScDeliveredNotificationListenerTests {

    @Test
    void publishesOneNotificationWithDeterministicDedupeKey() {
        List<NotificationProducerPort.NotificationCommand> captured = new ArrayList<>();
        ScDeliveredNotificationListener listener = new ScDeliveredNotificationListener(captured::add);
        UUID scId = UUID.randomUUID();

        listener.onSizeCardDelivered(new SizeCardDeliveredEvent(scId));
        listener.onSizeCardDelivered(new SizeCardDeliveredEvent(scId));

        assertEquals(2, captured.size());
        assertEquals(NotificationEventType.SC_DELIVERED, captured.get(0).eventType());
        assertEquals(NotificationPriority.NORMAL, captured.get(0).priority());
        assertEquals("SC_DELIVERED:" + scId, captured.get(0).dedupeKey());
        assertEquals(captured.get(0).dedupeKey(), captured.get(1).dedupeKey());
    }

    @Test
    void swallowsProducerFailureSoBusinessTransactionIsNeverAffected() {
        ScDeliveredNotificationListener listener = new ScDeliveredNotificationListener(cmd -> {
            throw new RuntimeException("simulated failure");
        });

        assertDoesNotThrow(() -> listener.onSizeCardDelivered(new SizeCardDeliveredEvent(UUID.randomUUID())));
    }
}
