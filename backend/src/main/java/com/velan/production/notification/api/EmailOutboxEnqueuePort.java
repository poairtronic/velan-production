package com.velan.production.notification.api;

import java.util.List;
import java.util.UUID;

public interface EmailOutboxEnqueuePort {
    void enqueueForNotification(NotificationRepositoryPort.NotificationRecord notification, List<UUID> recipientUserIds);
}
