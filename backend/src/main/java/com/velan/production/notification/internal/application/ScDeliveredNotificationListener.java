package com.velan.production.notification.internal.application;

import com.velan.production.execution.api.SizeCardDeliveredEvent;
import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.api.NotificationProducerPort;
import com.velan.production.notification.api.NotificationRecipientResolverPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Map;

@Component
public class ScDeliveredNotificationListener {

    private static final Logger log = LoggerFactory.getLogger(ScDeliveredNotificationListener.class);

    private final NotificationProducerPort producer;

    public ScDeliveredNotificationListener(NotificationProducerPort producer) {
        this.producer = producer;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onSizeCardDelivered(SizeCardDeliveredEvent event) {
        try {
            producer.publish(new NotificationProducerPort.NotificationCommand(
                    NotificationEventType.SC_DELIVERED,
                    NotificationPriority.NORMAL,
                    "Size Card Delivered",
                    "Size Card " + event.scId() + " has been automatically marked DELIVERED.",
                    "SIZE_CARD",
                    event.scId(),
                    "SC_DELIVERED:" + event.scId(),
                    Map.of("scId", event.scId().toString()),
                    NotificationRecipientResolverPort.RecipientScope.global()
            ));
        } catch (Exception ex) {
            log.error("Failed to publish SC_DELIVERED notification for scId={}", event.scId(), ex);
        }
    }
}
