package com.velan.production.notification.internal.application;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.api.NotificationProducerPort;
import com.velan.production.notification.api.NotificationRecipientResolverPort;
import com.velan.production.quality.api.QcPendingDispositionEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Map;

@Component
public class QcPendingDispositionNotificationListener {

    private static final Logger log = LoggerFactory.getLogger(QcPendingDispositionNotificationListener.class);

    private final NotificationProducerPort producer;

    public QcPendingDispositionNotificationListener(NotificationProducerPort producer) {
        this.producer = producer;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onQcPendingDisposition(QcPendingDispositionEvent event) {
        try {
            producer.publish(new NotificationProducerPort.NotificationCommand(
                    NotificationEventType.QC_PENDING_DISPOSITION,
                    NotificationPriority.HIGH,
                    "QC Pending Disposition",
                    event.exceptionCount() + " QC exception(s) awaiting PM disposition.",
                    "SIZE_CARD",
                    event.scId(),
                    "QC_PENDING_DISPOSITION:" + event.scProductId() + ":" + event.submitId(),
                    Map.of(
                            "scId", event.scId().toString(),
                            "scProductId", event.scProductId().toString(),
                            "exceptionCount", event.exceptionCount()
                    ),
                    NotificationRecipientResolverPort.RecipientScope.global()
            ));
        } catch (Exception ex) {
            log.error("Failed to publish QC_PENDING_DISPOSITION notification for scProductId={}",
                    event.scProductId(), ex);
        }
    }
}
