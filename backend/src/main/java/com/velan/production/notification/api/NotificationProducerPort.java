package com.velan.production.notification.api;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;

import java.util.Map;
import java.util.UUID;

public interface NotificationProducerPort {

    void publish(NotificationCommand command);

    record NotificationCommand(
            NotificationEventType eventType,
            NotificationPriority priority,
            String title,
            String body,
            String linkType,
            UUID linkTargetId,
            String dedupeKey,
            Map<String, Object> metadata,
            NotificationRecipientResolverPort.RecipientScope scope
    ) {
    }
}
