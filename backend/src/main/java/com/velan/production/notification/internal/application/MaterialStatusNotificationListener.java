package com.velan.production.notification.internal.application;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.api.NotificationProducerPort;
import com.velan.production.notification.api.NotificationRecipientResolverPort;
import com.velan.production.order.api.MaterialStatusChangedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Map;

@Component
public class MaterialStatusNotificationListener {

    private static final Logger log = LoggerFactory.getLogger(MaterialStatusNotificationListener.class);

    private final NotificationProducerPort producer;

    public MaterialStatusNotificationListener(NotificationProducerPort producer) {
        this.producer = producer;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onMaterialStatusChanged(MaterialStatusChangedEvent event) {
        NotificationEventType eventType = event.ready()
                ? NotificationEventType.MATERIAL_READY
                : NotificationEventType.MATERIAL_REDUCED;
        NotificationPriority priority = event.ready()
                ? NotificationPriority.NORMAL
                : NotificationPriority.CRITICAL;
        String title = event.ready() ? "Material Ready" : "Material Reduced";
        String body = event.ready()
                ? "Material is ready for product (" + event.pieceCount() + " piece(s))."
                : "RM reduced issued material quantity (" + event.pieceCount() + " piece(s) affected).";
        try {
            producer.publish(new NotificationProducerPort.NotificationCommand(
                    eventType,
                    priority,
                    title,
                    body,
                    "SIZE_CARD",
                    event.scId(),
                    eventType.name() + ":" + event.scProductId() + ":" + event.statusVersion(),
                    Map.of(
                            "scId", event.scId().toString(),
                            "scProductId", event.scProductId().toString(),
                            "pieceCount", event.pieceCount()
                    ),
                    NotificationRecipientResolverPort.RecipientScope.global()
            ));
        } catch (Exception ex) {
            log.error("Failed to publish {} notification for scProductId={}",
                    eventType, event.scProductId(), ex);
        }
    }
}
