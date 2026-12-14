package com.velan.production.notification.api;

import com.velan.production.notification.api.domain.NotificationEventType;

import java.util.Set;
import java.util.UUID;

public interface NotificationRecipientResolverPort {

    Set<UUID> resolveRecipients(NotificationEventType eventType, RecipientScope scope);

    record RecipientScope(
            UUID sectionId,
            UUID assignedOperatorId,
            UUID scOwnerId
    ) {
        public static RecipientScope global() {
            return new RecipientScope(null, null, null);
        }
    }
}
