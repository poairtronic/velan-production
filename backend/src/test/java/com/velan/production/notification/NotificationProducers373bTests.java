package com.velan.production.notification;

import com.velan.production.execution.api.DailyPriorityAssignedEvent;
import com.velan.production.integration.api.EcrDeliveryFailedEvent;
import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.api.NotificationProducerPort;
import com.velan.production.notification.internal.application.DailyPriorityAssignedNotificationListener;
import com.velan.production.notification.internal.application.EcrDeliveryFailedNotificationListener;
import com.velan.production.notification.internal.application.MaterialStatusNotificationListener;
import com.velan.production.notification.internal.application.QcPendingDispositionNotificationListener;
import com.velan.production.notification.internal.application.ReplacementAwaitingReleaseNotificationListener;
import com.velan.production.notification.internal.application.VendorDcAttentionNotificationListener;
import com.velan.production.order.api.MaterialStatusChangedEvent;
import com.velan.production.quality.api.QcPendingDispositionEvent;
import com.velan.production.quality.api.RejectAndRestartExecutedEvent;
import com.velan.production.vendor.api.VendorDcAttentionRaisedEvent;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

class NotificationProducers373bTests {

    @Test
    void qcPendingDispositionPublishesOnceWithDedupeAndSwallowsFailure() {
        List<NotificationProducerPort.NotificationCommand> captured = new ArrayList<>();
        QcPendingDispositionNotificationListener listener = new QcPendingDispositionNotificationListener(captured::add);
        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID submitId = UUID.randomUUID();

        listener.onQcPendingDisposition(new QcPendingDispositionEvent(scId, scProductId, submitId, 150));
        listener.onQcPendingDisposition(new QcPendingDispositionEvent(scId, scProductId, submitId, 150));

        assertEquals(2, captured.size());
        assertEquals(NotificationEventType.QC_PENDING_DISPOSITION, captured.get(0).eventType());
        assertEquals(NotificationPriority.HIGH, captured.get(0).priority());
        assertEquals(captured.get(0).dedupeKey(), captured.get(1).dedupeKey());

        QcPendingDispositionNotificationListener failing = new QcPendingDispositionNotificationListener(c -> {
            throw new RuntimeException("boom");
        });
        assertDoesNotThrow(() -> failing.onQcPendingDisposition(new QcPendingDispositionEvent(scId, scProductId, submitId, 1)));
    }

    @Test
    void materialReadyAndReducedPublishWithCorrectPrioritiesAndDedupe() {
        List<NotificationProducerPort.NotificationCommand> captured = new ArrayList<>();
        MaterialStatusNotificationListener listener = new MaterialStatusNotificationListener(captured::add);
        UUID scId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();

        listener.onMaterialStatusChanged(new MaterialStatusChangedEvent(scId, scProductId, true, 1L, 150));
        listener.onMaterialStatusChanged(new MaterialStatusChangedEvent(scId, scProductId, false, 2L, 150));

        assertEquals(2, captured.size());
        assertEquals(NotificationEventType.MATERIAL_READY, captured.get(0).eventType());
        assertEquals(NotificationPriority.NORMAL, captured.get(0).priority());
        assertEquals(NotificationEventType.MATERIAL_REDUCED, captured.get(1).eventType());
        assertEquals(NotificationPriority.CRITICAL, captured.get(1).priority());

        MaterialStatusNotificationListener failing = new MaterialStatusNotificationListener(c -> {
            throw new RuntimeException("boom");
        });
        assertDoesNotThrow(() -> failing.onMaterialStatusChanged(new MaterialStatusChangedEvent(scId, scProductId, true, 1L, 1)));
    }

    @Test
    void vendorDcAttentionPublishesOncePerRunWithDedupe() {
        List<NotificationProducerPort.NotificationCommand> captured = new ArrayList<>();
        VendorDcAttentionNotificationListener listener = new VendorDcAttentionNotificationListener(captured::add);
        UUID scId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();

        listener.onVendorDcAttentionRaised(new VendorDcAttentionRaisedEvent(scId, runId, 3));
        assertEquals(1, captured.size());
        assertEquals(NotificationEventType.VENDOR_DC_ATTENTION, captured.get(0).eventType());
        assertEquals("VENDOR_DC_ATTENTION:" + scId + ":" + runId, captured.get(0).dedupeKey());
    }

    @Test
    void ecrDeliveryFailedPublishesCriticalWithOutboxDedupe() {
        List<NotificationProducerPort.NotificationCommand> captured = new ArrayList<>();
        EcrDeliveryFailedNotificationListener listener = new EcrDeliveryFailedNotificationListener(captured::add);
        UUID outboxId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();

        listener.onEcrDeliveryFailed(new EcrDeliveryFailedEvent(outboxId, "DEAD_LETTER", scId));
        assertEquals(1, captured.size());
        assertEquals(NotificationEventType.ECR_DELIVERY_FAILED, captured.get(0).eventType());
        assertEquals(NotificationPriority.CRITICAL, captured.get(0).priority());
        assertEquals("ECR_DELIVERY_FAILED:" + outboxId + ":DEAD_LETTER", captured.get(0).dedupeKey());
    }

    @Test
    void replacementAwaitingReleaseReusesRejectAndRestartExecutedEvent() {
        List<NotificationProducerPort.NotificationCommand> captured = new ArrayList<>();
        ReplacementAwaitingReleaseNotificationListener listener = new ReplacementAwaitingReleaseNotificationListener(captured::add);
        UUID exceptionId = UUID.randomUUID();

        listener.onRejectAndRestartExecuted(new RejectAndRestartExecutedEvent(
                exceptionId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), Instant.now()));

        assertEquals(1, captured.size());
        assertEquals(NotificationEventType.REPLACEMENT_AWAITING_RELEASE, captured.get(0).eventType());
        assertEquals(NotificationPriority.HIGH, captured.get(0).priority());
        assertEquals("REPLACEMENT_AWAITING_RELEASE:" + exceptionId, captured.get(0).dedupeKey());
    }

    @Test
    void dailyPriorityAssignedPublishesWithAssigneeScope() {
        List<NotificationProducerPort.NotificationCommand> captured = new ArrayList<>();
        DailyPriorityAssignedNotificationListener listener = new DailyPriorityAssignedNotificationListener(captured::add);
        UUID assigneeId = UUID.randomUUID();
        UUID entryId = UUID.randomUUID();
        UUID sectionId = UUID.randomUUID();

        listener.onDailyPriorityAssigned(new DailyPriorityAssignedEvent(assigneeId, entryId, sectionId, 5));
        assertEquals(1, captured.size());
        assertEquals(NotificationEventType.DAILY_PRIORITY_ASSIGNED, captured.get(0).eventType());
        assertEquals(assigneeId, captured.get(0).scope().assignedOperatorId());
        assertEquals(sectionId, captured.get(0).scope().sectionId());
    }
}
