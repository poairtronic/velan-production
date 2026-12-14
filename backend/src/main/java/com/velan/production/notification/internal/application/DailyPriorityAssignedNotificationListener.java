package com.velan.production.notification.internal.application;

import com.velan.production.execution.api.DailyPriorityAssignedEvent;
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
public class DailyPriorityAssignedNotificationListener {

    private static final Logger log = LoggerFactory.getLogger(DailyPriorityAssignedNotificationListener.class);

    private final NotificationProducerPort producer;

    public DailyPriorityAssignedNotificationListener(NotificationProducerPort producer) {
        this.producer = producer;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onDailyPriorityAssigned(DailyPriorityAssignedEvent event) {
        try {
            producer.publish(new NotificationProducerPort.NotificationCommand(
                    NotificationEventType.DAILY_PRIORITY_ASSIGNED,
                    NotificationPriority.NORMAL,
                    "Daily Priority Assigned",
                    event.itemCount() + " daily priority item(s) assigned to you.",
                    "DAILY_PRIORITY",
                    event.entryId(),
                    "DAILY_PRIORITY_ASSIGNED:" + event.assigneeId() + ":" + event.entryId(),
                    Map.of(
                            "assigneeId", event.assigneeId().toString(),
                            "entryId", event.entryId().toString(),
                            "itemCount", event.itemCount()
                    ),
                    new NotificationRecipientResolverPort.RecipientScope(event.sectionId(), event.assigneeId(), null)
            ));
        } catch (Exception ex) {
            log.error("Failed to publish DAILY_PRIORITY_ASSIGNED notification for assigneeId={}",
                    event.assigneeId(), ex);
        }
    }
}
