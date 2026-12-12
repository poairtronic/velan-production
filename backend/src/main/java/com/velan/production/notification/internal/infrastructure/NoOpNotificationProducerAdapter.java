package com.velan.production.notification.internal.infrastructure;

import com.velan.production.notification.api.NotificationProducerPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "app.notifications", name = "enabled", havingValue = "false", matchIfMissing = true)
public class NoOpNotificationProducerAdapter implements NotificationProducerPort {

    private static final Logger log = LoggerFactory.getLogger(NoOpNotificationProducerAdapter.class);

    @Override
    public void publish(NotificationCommand command) {
        log.debug("Notification producer (no-op/in-memory): eventType={}, dedupeKey={}",
                command.eventType(), command.dedupeKey());
    }
}
