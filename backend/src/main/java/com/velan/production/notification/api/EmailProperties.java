package com.velan.production.notification.api;

import com.velan.production.notification.api.domain.EmailMode;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "app.notifications.email")
public record EmailProperties(
        EmailMode mode,
        String from,
        int batchSize,
        Duration pollInterval,
        Duration staleInFlightAfter,
        int retentionDays
) {
    public EmailProperties {
        if (mode == null) {
            mode = EmailMode.DISABLED;
        }
        if (batchSize <= 0) {
            batchSize = 10;
        }
        if (pollInterval == null || pollInterval.isNegative() || pollInterval.isZero()) {
            pollInterval = Duration.ofSeconds(10);
        }
        if (staleInFlightAfter == null || staleInFlightAfter.isNegative() || staleInFlightAfter.isZero()) {
            staleInFlightAfter = Duration.ofMinutes(5);
        }
        if (retentionDays <= 0) {
            retentionDays = 30;
        }
    }

    public static EmailProperties defaults() {
        return new EmailProperties(EmailMode.DISABLED, null, 10, Duration.ofSeconds(10), Duration.ofMinutes(5), 30);
    }
}
