package com.velan.production.notification;

import com.velan.production.execution.api.DailyPriorityAssignedEvent;
import com.velan.production.execution.api.SizeCardDeliveredEvent;
import com.velan.production.integration.api.EcrDeliveryFailedEvent;
import com.velan.production.notification.api.NotificationProducerPort;
import com.velan.production.notification.internal.application.DailyPriorityAssignedNotificationListener;
import com.velan.production.notification.internal.application.EcrDeliveryFailedNotificationListener;
import com.velan.production.notification.internal.application.MaterialStatusNotificationListener;
import com.velan.production.notification.internal.application.QcPendingDispositionNotificationListener;
import com.velan.production.notification.internal.application.ReplacementAwaitingReleaseNotificationListener;
import com.velan.production.notification.internal.application.ScDeliveredNotificationListener;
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

class NotificationProducerMatrix376bTests {

    private static NotificationProducerPort failingProducer() {
        return cmd -> { throw new RuntimeException("boom"); };
    }

    @Test void scDeliveredProducerFailureSwallowed() {
        assertDoesNotThrow(() -> new ScDeliveredNotificationListener(failingProducer())
                .onSizeCardDelivered(new SizeCardDeliveredEvent(UUID.randomUUID())));
    }

    @Test void scDeliveredBulk150GivesOneCall() {
        List<NotificationProducerPort.NotificationCommand> out = new ArrayList<>();
        new ScDeliveredNotificationListener(out::add).onSizeCardDelivered(new SizeCardDeliveredEvent(UUID.randomUUID()));
        assertEquals(1, out.size());
    }

    @Test void scDeliveredReplaySameDedupeKey() {
        List<NotificationProducerPort.NotificationCommand> out = new ArrayList<>();
        UUID id = UUID.randomUUID();
        ScDeliveredNotificationListener l = new ScDeliveredNotificationListener(out::add);
        l.onSizeCardDelivered(new SizeCardDeliveredEvent(id));
        l.onSizeCardDelivered(new SizeCardDeliveredEvent(id));
        assertEquals(out.get(0).dedupeKey(), out.get(1).dedupeKey());
    }

    @Test void qcPendingDispositionProducerFailureSwallowed() {
        assertDoesNotThrow(() -> new QcPendingDispositionNotificationListener(failingProducer())
                .onQcPendingDisposition(new QcPendingDispositionEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1)));
    }

    @Test void qcPendingDispositionBulk150GivesOneCall() {
        List<NotificationProducerPort.NotificationCommand> out = new ArrayList<>();
        new QcPendingDispositionNotificationListener(out::add)
                .onQcPendingDisposition(new QcPendingDispositionEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 150));
        assertEquals(1, out.size());
    }

    @Test void qcPendingDispositionReplaySameDedupeKey() {
        List<NotificationProducerPort.NotificationCommand> out = new ArrayList<>();
        UUID sc = UUID.randomUUID();
        UUID prod = UUID.randomUUID();
        UUID sub = UUID.randomUUID();
        QcPendingDispositionNotificationListener l = new QcPendingDispositionNotificationListener(out::add);
        l.onQcPendingDisposition(new QcPendingDispositionEvent(sc, prod, sub, 5));
        l.onQcPendingDisposition(new QcPendingDispositionEvent(sc, prod, sub, 5));
        assertEquals(out.get(0).dedupeKey(), out.get(1).dedupeKey());
    }

    @Test void materialReadyProducerFailureSwallowed() {
        assertDoesNotThrow(() -> new MaterialStatusNotificationListener(failingProducer())
                .onMaterialStatusChanged(new MaterialStatusChangedEvent(UUID.randomUUID(), UUID.randomUUID(), true, 1L, 1)));
    }

    @Test void materialReadyBulk150GivesOneCall() {
        List<NotificationProducerPort.NotificationCommand> out = new ArrayList<>();
        new MaterialStatusNotificationListener(out::add)
                .onMaterialStatusChanged(new MaterialStatusChangedEvent(UUID.randomUUID(), UUID.randomUUID(), true, 1L, 150));
        assertEquals(1, out.size());
    }

    @Test void materialReadyReplaySameDedupeKey() {
        List<NotificationProducerPort.NotificationCommand> out = new ArrayList<>();
        UUID sc = UUID.randomUUID();
        UUID prod = UUID.randomUUID();
        MaterialStatusNotificationListener l = new MaterialStatusNotificationListener(out::add);
        l.onMaterialStatusChanged(new MaterialStatusChangedEvent(sc, prod, true, 10L, 5));
        l.onMaterialStatusChanged(new MaterialStatusChangedEvent(sc, prod, true, 10L, 5));
        assertEquals(out.get(0).dedupeKey(), out.get(1).dedupeKey());
    }

    @Test void materialReducedProducerFailureSwallowed() {
        assertDoesNotThrow(() -> new MaterialStatusNotificationListener(failingProducer())
                .onMaterialStatusChanged(new MaterialStatusChangedEvent(UUID.randomUUID(), UUID.randomUUID(), false, 1L, 1)));
    }

    @Test void materialReducedBulk150GivesOneCall() {
        List<NotificationProducerPort.NotificationCommand> out = new ArrayList<>();
        new MaterialStatusNotificationListener(out::add)
                .onMaterialStatusChanged(new MaterialStatusChangedEvent(UUID.randomUUID(), UUID.randomUUID(), false, 1L, 150));
        assertEquals(1, out.size());
    }

    @Test void materialReducedReplaySameDedupeKey() {
        List<NotificationProducerPort.NotificationCommand> out = new ArrayList<>();
        UUID sc = UUID.randomUUID();
        UUID prod = UUID.randomUUID();
        MaterialStatusNotificationListener l = new MaterialStatusNotificationListener(out::add);
        l.onMaterialStatusChanged(new MaterialStatusChangedEvent(sc, prod, false, 20L, 5));
        l.onMaterialStatusChanged(new MaterialStatusChangedEvent(sc, prod, false, 20L, 5));
        assertEquals(out.get(0).dedupeKey(), out.get(1).dedupeKey());
    }

    @Test void vendorDcAttentionProducerFailureSwallowed() {
        assertDoesNotThrow(() -> new VendorDcAttentionNotificationListener(failingProducer())
                .onVendorDcAttentionRaised(new VendorDcAttentionRaisedEvent(UUID.randomUUID(), UUID.randomUUID(), 1)));
    }

    @Test void vendorDcAttentionBulk150GivesOneCall() {
        List<NotificationProducerPort.NotificationCommand> out = new ArrayList<>();
        new VendorDcAttentionNotificationListener(out::add)
                .onVendorDcAttentionRaised(new VendorDcAttentionRaisedEvent(UUID.randomUUID(), UUID.randomUUID(), 150));
        assertEquals(1, out.size());
    }

    @Test void vendorDcAttentionReplaySameDedupeKey() {
        List<NotificationProducerPort.NotificationCommand> out = new ArrayList<>();
        UUID sc = UUID.randomUUID();
        UUID run = UUID.randomUUID();
        VendorDcAttentionNotificationListener l = new VendorDcAttentionNotificationListener(out::add);
        l.onVendorDcAttentionRaised(new VendorDcAttentionRaisedEvent(sc, run, 2));
        l.onVendorDcAttentionRaised(new VendorDcAttentionRaisedEvent(sc, run, 2));
        assertEquals(out.get(0).dedupeKey(), out.get(1).dedupeKey());
    }

    @Test void ecrDeliveryFailedProducerFailureSwallowed() {
        assertDoesNotThrow(() -> new EcrDeliveryFailedNotificationListener(failingProducer())
                .onEcrDeliveryFailed(new EcrDeliveryFailedEvent(UUID.randomUUID(), "DEAD_LETTER", null)));
    }

    @Test void ecrDeliveryFailedBulk150GivesOneCall() {
        List<NotificationProducerPort.NotificationCommand> out = new ArrayList<>();
        new EcrDeliveryFailedNotificationListener(out::add)
                .onEcrDeliveryFailed(new EcrDeliveryFailedEvent(UUID.randomUUID(), "AMBIGUOUS_TIMEOUT", null));
        assertEquals(1, out.size());
    }

    @Test void ecrDeliveryFailedReplaySameDedupeKey() {
        List<NotificationProducerPort.NotificationCommand> out = new ArrayList<>();
        UUID id = UUID.randomUUID();
        EcrDeliveryFailedNotificationListener l = new EcrDeliveryFailedNotificationListener(out::add);
        l.onEcrDeliveryFailed(new EcrDeliveryFailedEvent(id, "DEAD_LETTER", null));
        l.onEcrDeliveryFailed(new EcrDeliveryFailedEvent(id, "DEAD_LETTER", null));
        assertEquals(out.get(0).dedupeKey(), out.get(1).dedupeKey());
    }

    @Test void replacementAwaitingReleaseProducerFailureSwallowed() {
        assertDoesNotThrow(() -> new ReplacementAwaitingReleaseNotificationListener(failingProducer())
                .onRejectAndRestartExecuted(new RejectAndRestartExecutedEvent(
                        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), Instant.now())));
    }

    @Test void replacementAwaitingReleaseBulk150GivesOneCall() {
        List<NotificationProducerPort.NotificationCommand> out = new ArrayList<>();
        new ReplacementAwaitingReleaseNotificationListener(out::add)
                .onRejectAndRestartExecuted(new RejectAndRestartExecutedEvent(
                        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), Instant.now()));
        assertEquals(1, out.size());
    }

    @Test void replacementAwaitingReleaseReplaySameDedupeKey() {
        List<NotificationProducerPort.NotificationCommand> out = new ArrayList<>();
        UUID ex = UUID.randomUUID();
        ReplacementAwaitingReleaseNotificationListener l = new ReplacementAwaitingReleaseNotificationListener(out::add);
        RejectAndRestartExecutedEvent ev = new RejectAndRestartExecutedEvent(
                ex, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), Instant.now());
        l.onRejectAndRestartExecuted(ev);
        l.onRejectAndRestartExecuted(ev);
        assertEquals(out.get(0).dedupeKey(), out.get(1).dedupeKey());
    }

    @Test void dailyPriorityAssignedProducerFailureSwallowed() {
        assertDoesNotThrow(() -> new DailyPriorityAssignedNotificationListener(failingProducer())
                .onDailyPriorityAssigned(new DailyPriorityAssignedEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1)));
    }

    @Test void dailyPriorityAssignedBulk150GivesOneCall() {
        List<NotificationProducerPort.NotificationCommand> out = new ArrayList<>();
        new DailyPriorityAssignedNotificationListener(out::add)
                .onDailyPriorityAssigned(new DailyPriorityAssignedEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 150));
        assertEquals(1, out.size());
    }

    @Test void dailyPriorityAssignedReplaySameDedupeKey() {
        List<NotificationProducerPort.NotificationCommand> out = new ArrayList<>();
        UUID op = UUID.randomUUID();
        UUID entry = UUID.randomUUID();
        DailyPriorityAssignedNotificationListener l = new DailyPriorityAssignedNotificationListener(out::add);
        l.onDailyPriorityAssigned(new DailyPriorityAssignedEvent(op, entry, UUID.randomUUID(), 1));
        l.onDailyPriorityAssigned(new DailyPriorityAssignedEvent(op, entry, UUID.randomUUID(), 1));
        assertEquals(out.get(0).dedupeKey(), out.get(1).dedupeKey());
    }
}
