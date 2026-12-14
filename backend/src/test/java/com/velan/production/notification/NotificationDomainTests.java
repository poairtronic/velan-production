package com.velan.production.notification;

import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.notification.api.NotificationProperties;
import com.velan.production.notification.api.NotificationRecipientResolverPort;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class NotificationDomainTests {

    @Test
    void priorityHasFourLevels() {
        assertEquals(4, NotificationPriority.values().length);
    }

    @Test
    void eventTypeHasEightV1Values() {
        assertEquals(8, NotificationEventType.values().length);
    }

    @Test
    void propertiesDefaultsMatchOwnerDecisions() {
        NotificationProperties props = NotificationProperties.defaults();
        assertEquals(30, props.retentionDays());
        assertEquals(30, props.pollingIntervalSeconds());
        assertFalse(props.sseEnabled());
    }

    @Test
    void recipientScopeGlobalHasNullFields() {
        NotificationRecipientResolverPort.RecipientScope scope =
                NotificationRecipientResolverPort.RecipientScope.global();
        assertNull(scope.sectionId());
        assertNull(scope.assignedOperatorId());
        assertNull(scope.scOwnerId());
    }
}
