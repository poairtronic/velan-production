package com.velan.production.notification.internal.application;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.api.NotificationProducerPort;
import com.velan.production.notification.api.NotificationRecipientResolverPort;
import com.velan.production.quality.api.RejectAndRestartExecutedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Map;

@Component
public class ReplacementAwaitingReleaseNotificationListener {

    private static final Logger log = LoggerFactory.getLogger(ReplacementAwaitingReleaseNotificationListener.class);

    private final NotificationProducerPort producer;

    public ReplacementAwaitingReleaseNotificationListener(NotificationProducerPort producer) {
        this.producer = producer;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onRejectAndRestartExecuted(RejectAndRestartExecutedEvent event) {
        try {
            producer.publish(new NotificationProducerPort.NotificationCommand(
                    NotificationEventType.REPLACEMENT_AWAITING_RELEASE,
                    NotificationPriority.HIGH,
                    "Replacement Piece Awaiting Release",
                    "Replacement piece " + event.replacementPieceId() + " is awaiting PM release.",
                    "SIZE_CARD",
                    event.scId(),
                    "REPLACEMENT_AWAITING_RELEASE:" + event.exceptionId(),
                    Map.of(
                            "scId", event.scId().toString(),
                            "scProductId", event.scProductId().toString(),
                            "replacementPieceId", event.replacementPieceId().toString(),
                            "exceptionId", event.exceptionId().toString()
                    ),
                    NotificationRecipientResolverPort.RecipientScope.global()
            ));
        } catch (Exception ex) {
            log.error("Failed to publish REPLACEMENT_AWAITING_RELEASE notification for exceptionId={}",
                    event.exceptionId(), ex);
        }
    }
}
