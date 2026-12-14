package com.velan.production.notification.internal.application;

import com.velan.production.integration.api.EcrDeliveryFailedEvent;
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
public class EcrDeliveryFailedNotificationListener {

    private static final Logger log = LoggerFactory.getLogger(EcrDeliveryFailedNotificationListener.class);

    private final NotificationProducerPort producer;

    public EcrDeliveryFailedNotificationListener(NotificationProducerPort producer) {
        this.producer = producer;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onEcrDeliveryFailed(EcrDeliveryFailedEvent event) {
        try {
            producer.publish(new NotificationProducerPort.NotificationCommand(
                    NotificationEventType.ECR_DELIVERY_FAILED,
                    NotificationPriority.CRITICAL,
                    "ECR Delivery Failed",
                    "ECR outbox event " + event.outboxEventId() + " reached " + event.targetStatus() + ".",
                    "SIZE_CARD",
                    event.scId(),
                    "ECR_DELIVERY_FAILED:" + event.outboxEventId() + ":" + event.targetStatus(),
                    Map.of(
                            "outboxEventId", event.outboxEventId().toString(),
                            "targetStatus", event.targetStatus()
                    ),
                    NotificationRecipientResolverPort.RecipientScope.global()
            ));
        } catch (Exception ex) {
            log.error("Failed to publish ECR_DELIVERY_FAILED notification for outboxEventId={}",
                    event.outboxEventId(), ex);
        }
    }
}
