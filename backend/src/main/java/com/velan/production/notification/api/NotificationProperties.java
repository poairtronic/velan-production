package com.velan.production.notification.api;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.notifications")
public record NotificationProperties(
        boolean enabled,
        int retentionDays,
        int pollingIntervalSeconds,
        boolean sseEnabled
) {
    public NotificationProperties {
        if (retentionDays <= 0) {
            retentionDays = 30;
        }
        if (pollingIntervalSeconds <= 0) {
            pollingIntervalSeconds = 30;
        }
    }

    public static NotificationProperties defaults() {
        return new NotificationProperties(false, 30, 30, false);
    }
}
